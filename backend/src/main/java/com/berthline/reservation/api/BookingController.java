package com.berthline.reservation.api;

import com.berthline.reservation.application.BookingCommand;
import com.berthline.reservation.application.BookingFacade;
import com.berthline.reservation.application.BookingView;
import com.berthline.reservation.domain.AllocationMode;
import com.berthline.reservation.domain.ReservationError;
import com.berthline.shared.error.ApiException;
import com.berthline.shared.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in user's bookings. The user always comes from the token, never from the request. */
@Tag(name = "Bookings", description = "Hold seats, view, release, cancel bookings and download tickets")
@RestController
@RequestMapping("/api/v1/bookings")
public class BookingController {

    record SeatChoice(@NotBlank @Pattern(regexp = "^[A-Za-z]{1,2}[0-9]{1,2}$") String coachCode,
            @NotNull @Min(1) @Max(200) Integer seatNo) {
    }

    record PassengerRequest(
            @NotBlank @Size(max = 60) @Pattern(regexp = "^[\\p{L} .'-]+$", message = "may contain letters, spaces and . ' - only") String name,
            @NotNull @Min(value = 5, message = "must be at least 5 (younger children travel free without a seat)") @Max(125) Integer age,
            @NotBlank @Pattern(regexp = "^[MFT]$", message = "must be M, F or T") String gender,
            @Pattern(regexp = "^(LB|MB|UB|SL|SU|WS|MS|AS)$") String berthPreference,
            @Valid SeatChoice seat) {
    }

    record CreateBookingRequest(
            @NotBlank @Pattern(regexp = "^[0-9]{4,5}$") String train,
            @NotBlank @Size(max = 8) String from,
            @NotBlank @Size(max = 8) String to,
            @NotNull LocalDate date,
            @NotBlank @Pattern(regexp = "^(SL|3A|2A|1A|CC|EC)$") String travelClass,
            @Pattern(regexp = "^(GENERAL|TATKAL)$") String quota,
            @NotNull AllocationMode allocationMode,
            Boolean confirmedOnly,
            @NotNull @Size(min = 1, max = 6) List<@Valid @NotNull PassengerRequest> passengers) {

        BookingCommand toCommand() {
            return new BookingCommand(train, from.strip().toUpperCase(Locale.ROOT), to.strip().toUpperCase(Locale.ROOT), date,
                    travelClass, quota == null ? "GENERAL" : quota, allocationMode, Boolean.TRUE.equals(confirmedOnly),
                    passengers.stream().map(p -> new BookingCommand.Passenger(p.name().strip(), p.age(), p.gender(),
                            p.berthPreference(),
                            p.seat() == null ? null : p.seat().coachCode().toUpperCase(Locale.ROOT),
                            p.seat() == null ? null : p.seat().seatNo())).toList());
        }
    }

    private final BookingFacade bookings;

    BookingController(BookingFacade bookings) {
        this.bookings = bookings;
    }

    @Operation(summary = "Hold seats for a journey (manual seat choice or automatic allocation)",
            description = "Send a new Idempotency-Key for every booking attempt; retrying with the same key "
                    + "returns the first result instead of booking twice.")
    @PostMapping
    public ResponseEntity<?> create(@AuthenticationPrincipal Jwt jwt,
            @Parameter(description = "8-64 letters, digits, dashes or underscores, unique per booking attempt")
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateBookingRequest request) {
        BookingFacade.CreateResult result = bookings.create(userId(jwt), idempotencyKey, request, request.toCommand());
        if (result.replay() != null) {
            return ResponseEntity.status(result.replay().status()).contentType(MediaType.APPLICATION_JSON)
                    .header("Idempotent-Replayed", "true").body(result.replay().body());
        }
        BookingView view = result.booking();
        return ResponseEntity.created(URI.create("/api/v1/bookings/" + view.ref())).body(view);
    }

    @Operation(summary = "My bookings, newest first")
    @GetMapping
    public PageResponse<BookingView.Summary> mine(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return bookings.mine(userId(jwt), page, size);
    }

    @Operation(summary = "One of my bookings, with passengers, fare and status history")
    @GetMapping("/{ref}")
    public BookingView get(@AuthenticationPrincipal Jwt jwt, @PathVariable String ref) {
        return bookings.get(userId(jwt), parse(ref));
    }

    @Operation(summary = "TESTS ONLY: confirm held seats without paying (exists only where enabled)")
    @PostMapping("/{ref}/confirm-without-payment")
    public BookingView confirmWithoutPayment(@AuthenticationPrincipal Jwt jwt, @PathVariable String ref) {
        return bookings.confirmWithoutPayment(userId(jwt), parse(ref));
    }

    @Operation(summary = "Give the held seats back before paying")
    @DeleteMapping("/{ref}/hold")
    public BookingView release(@AuthenticationPrincipal Jwt jwt, @PathVariable String ref) {
        return bookings.release(userId(jwt), parse(ref));
    }

    record CancelRequest(@Size(max = 6) List<@NotNull @Min(1) @Max(6) Integer> passengers) {
    }

    @Operation(summary = "Cancel some or all passengers of a confirmed booking",
            description = "List passenger numbers (as on the ticket) or send no list to cancel everyone left. Charges "
                    + "follow the simulated cancellation rules; the refund is paid back through the simulated gateway. "
                    + "Send a new Idempotency-Key for every cancellation.")
    @PostMapping("/{ref}/cancellations")
    public ResponseEntity<?> cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable String ref,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody(required = false) CancelRequest request) {
        BookingFacade.CancelResult result = bookings.cancel(userId(jwt), parse(ref), idempotencyKey,
                request == null ? null : request.passengers());
        if (result.replay() != null) {
            return ResponseEntity.status(result.replay().status()).contentType(MediaType.APPLICATION_JSON)
                    .header("Idempotent-Replayed", "true").body(result.replay().body());
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(result.result());
    }

    @Operation(summary = "The ticket as a PDF (confirmed bookings only; marked as a simulation on every page)")
    @GetMapping(value = "/{ref}/ticket.pdf", produces = {MediaType.APPLICATION_PDF_VALUE, MediaType.APPLICATION_JSON_VALUE})
    public ResponseEntity<byte[]> ticket(@AuthenticationPrincipal Jwt jwt, @PathVariable String ref) {
        BookingFacade.Ticket ticket = bookings.ticket(userId(jwt), parse(ref));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header("Content-Disposition", "attachment; filename=\"berthline-ticket-" + ticket.pnr() + ".pdf\"")
                .header("Cache-Control", "no-store")
                .body(ticket.pdf());
    }

    private static long userId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }

    private static UUID parse(String ref) {
        try {
            return UUID.fromString(ref);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ReservationError.BOOKING_NOT_FOUND, "No such booking.");
        }
    }
}
