package com.berthline.reservation.application;

import com.berthline.inventory.InventoryApi;
import com.berthline.inventory.InventoryApi.SeatRef;
import com.berthline.inventory.SeatConflictException;
import com.berthline.reservation.domain.AllocationMode;
import com.berthline.reservation.domain.Booking;
import com.berthline.reservation.domain.BookingStatus;
import com.berthline.reservation.domain.ReservationError;
import com.berthline.reservation.infrastructure.BookingRepository;
import com.berthline.shared.error.ApiException;
import com.berthline.shared.idempotency.IdempotencyService;
import com.berthline.shared.idempotency.IdempotencyService.StoredResponse;
import com.berthline.shared.web.PageResponse;
import com.berthline.shared.ratelimit.RateLimiter;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Entry point for bookings. Owns the transactions, so that it can:
 * <ul>
 *   <li>record the Idempotency-Key in the same transaction as the booking (both commit or neither);</li>
 *   <li>retry an automatic allocation that lost a race to a manual hold (fresh transaction, fresh seats);</li>
 *   <li>retry once after a database deadlock;</li>
 *   <li>after a failed manual hold, tell the passenger exactly which chosen seats are taken.</li>
 * </ul>
 */
@Service
public class BookingFacade {

    /** A fresh result, or the stored response of an earlier request with the same key. */
    public record CreateResult(BookingView booking, StoredResponse replay) {
    }

    static final String CREATE = "CREATE_BOOKING";
    static final String CANCEL = "CANCEL_BOOKING";
    private static final int AUTO_ATTEMPTS = 3;
    private static final Logger log = LoggerFactory.getLogger(BookingFacade.class);

    private final BookingService service;
    private final BookingRepository bookings;
    private final BookingViews views;
    private final InventoryApi inventory;
    private final IdempotencyService idempotency;
    private final TransactionTemplate transactions;
    private final RateLimiter rateLimiter;
    private final BookingProperties properties;
    private final CancellationService cancellations;
    private final TicketDocument tickets;
    private final int pnrPerMinute;

    BookingFacade(BookingService service, BookingRepository bookings, BookingViews views, InventoryApi inventory,
            IdempotencyService idempotency, TransactionTemplate transactions, RateLimiter rateLimiter,
            BookingProperties properties, CancellationService cancellations, TicketDocument tickets,
            @Value("${berthline.pnr.enquiries-per-minute:30}") int pnrPerMinute) {
        this.cancellations = cancellations;
        this.tickets = tickets;
        this.pnrPerMinute = pnrPerMinute;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.service = service;
        this.bookings = bookings;
        this.views = views;
        this.inventory = inventory;
        this.idempotency = idempotency;
        this.transactions = transactions;
    }

    public CreateResult create(long userId, String idempotencyKey, Object rawRequest, BookingCommand cmd) {
        IdempotencyService.requireValidKey(idempotencyKey);
        if ("TATKAL".equals(cmd.quota())
                && !rateLimiter.tryAcquire("tatkal:" + userId, properties.tatkalAttemptsPerMinute(), Duration.ofMinutes(1))) {
            throw new ApiException(ReservationError.TOO_MANY_ATTEMPTS,
                    "Too many Tatkal booking attempts from this account. Wait a minute and try again.");
        }
        String hash = idempotency.hash(rawRequest);
        for (int attempt = 1; ; attempt++) {
            try {
                return transactions.execute(tx -> {
                    Optional<StoredResponse> stored = idempotency.claim(userId, CREATE, idempotencyKey, hash);
                    if (stored.isPresent()) {
                        return new CreateResult(null, stored.get());
                    }
                    BookingView view = service.create(userId, cmd);
                    idempotency.complete(userId, CREATE, idempotencyKey, 201, view);
                    return new CreateResult(view, null);
                });
            } catch (SeatConflictException ex) {
                if (cmd.mode() == AllocationMode.AUTO && attempt < AUTO_ATTEMPTS) {
                    log.debug("Automatic allocation lost a race on attempt {}; retrying", attempt);
                    continue;
                }
                throw seatsTaken(cmd);
            } catch (PessimisticLockingFailureException ex) {
                if (attempt < 2) {
                    log.info("Booking transaction hit a lock conflict; retrying once");
                    continue;
                }
                throw new ApiException(ReservationError.BUSY, "Many people are booking this train right now. Please try again.");
            }
        }
    }

    /** Simulated confirmation (no payment). A hold that ran out expires the booking, then the error is reported. */
    public BookingView confirmWithoutPayment(long userId, UUID ref) {
        BookingService.ConfirmOutcome outcome = transactions.execute(tx -> service.confirmWithoutPayment(userId, ref));
        if (outcome == BookingService.ConfirmOutcome.EXPIRED) {
            throw new ApiException(ReservationError.HOLD_EXPIRED,
                    "The seat hold ran out before confirmation, so the seats were released. Please book again.");
        }
        return transactions.execute(tx -> service.view(ref));
    }

    public BookingView release(long userId, UUID ref) {
        return transactions.execute(tx -> service.release(userId, ref));
    }

    public PageResponse<BookingView.Summary> mine(long userId, int page, int size) {
        return transactions.execute(tx -> {
            Instant now = inventory.databaseNow();
            return PageResponse.of(bookings.findMine(userId, PageRequest.of(page, size)), b -> views.summary(b, now));
        });
    }

    /** Someone else's booking is reported as not found, so booking references cannot be probed. */
    public BookingView get(long userId, UUID ref) {
        return transactions.execute(tx -> {
            Booking booking = bookings.findByPublicRef(ref).filter(b -> b.getUserId().equals(userId))
                    .orElseThrow(BookingService::notFound);
            return views.detail(booking, inventory.databaseNow());
        });
    }

    // ---- cancellation, ticket, PNR -------------------------------------------------------------

    /** A fresh result, or the stored response of an earlier request with the same key. */
    public record CancelResult(CancellationService.Result result, StoredResponse replay) {
    }

    public CancelResult cancel(long userId, UUID ref, String idempotencyKey, List<Integer> passengers) {
        IdempotencyService.requireValidKey(idempotencyKey);
        List<Integer> chosen = passengers == null ? List.of() : passengers;
        String hash = idempotency.hash(Map.of("ref", ref.toString(), "passengers", chosen));
        for (int attempt = 1; ; attempt++) {
            try {
                return transactions.execute(tx -> {
                    Optional<StoredResponse> stored = idempotency.claim(userId, CANCEL, idempotencyKey, hash);
                    if (stored.isPresent()) {
                        return new CancelResult(null, stored.get());
                    }
                    CancellationService.Result result = cancellations.cancel(userId, ref, chosen);
                    idempotency.complete(userId, CANCEL, idempotencyKey, 201, result);
                    return new CancelResult(result, null);
                });
            } catch (PessimisticLockingFailureException ex) {
                if (attempt < 2) {
                    log.info("Cancellation hit a lock conflict; retrying once");
                    continue;
                }
                throw new ApiException(ReservationError.BUSY, "Many people are booking this train right now. Please try again.");
            }
        }
    }

    /** The ticket PDF of one of my bookings; only once it is confirmed (and while someone still travels). */
    public Ticket ticket(long userId, UUID ref) {
        return transactions.execute(tx -> {
            Booking booking = bookings.findByPublicRef(ref).filter(b -> b.getUserId().equals(userId))
                    .orElseThrow(BookingService::notFound);
            if (booking.getStatus() != BookingStatus.CONFIRMED && booking.getStatus() != BookingStatus.PARTIALLY_CANCELLED) {
                throw new ApiException(ReservationError.TICKET_NOT_AVAILABLE, "A ticket exists only for a confirmed booking; this one is "
                        + booking.getStatus().name().toLowerCase().replace('_', ' ') + ".");
            }
            return new Ticket(booking.getPnr(), tickets.render(booking, inventory.databaseNow()));
        });
    }

    public record Ticket(String pnr, byte[] pdf) {
    }

    /**
     * Public PNR status, limited per client address so PNRs cannot be harvested by trying numbers. Unknown,
     * malformed and not-yet-confirmed PNRs all read as "not found".
     */
    public PnrView pnr(String pnr, String clientKey) {
        if (!rateLimiter.tryAcquire("pnr:" + clientKey, pnrPerMinute, Duration.ofMinutes(1))) {
            throw new ApiException(ReservationError.TOO_MANY_ATTEMPTS, "Too many PNR enquiries. Wait a minute and try again.");
        }
        if (pnr == null || !pnr.matches("^[1-9][0-9]{9}$")) {
            throw pnrNotFound();
        }
        return transactions.execute(tx -> {
            Booking b = bookings.findByPnr(pnr).orElseThrow(BookingFacade::pnrNotFound);
            Map<Long, Integer> positions = inventory.waitlistPositions(b.getId());
            List<PnrView.Passenger> passengers = b.getPassengers().stream()
                    .map(p -> new PnrView.Passenger(p.getOrdinal(), PnrFormat.mask(p.getName()), PnrFormat.booked(p),
                            PnrFormat.current(p, positions.get(p.getId()))))
                    .toList();
            return new PnrView(b.getPnr(), new BookingView.Train(b.getTrainNumber(), b.getTrainName()), b.getJourneyDate(),
                    b.getDepartureAt(), b.getArrivalAt(), new BookingView.Station(b.getBoardingCode(), b.getBoardingName()),
                    new BookingView.Station(b.getDestinationCode(), b.getDestinationName()), b.getTravelClass(), b.getQuota(),
                    b.getStatus().name(), "NOT_PREPARED", passengers);
        });
    }

    private static ApiException pnrNotFound() {
        return new ApiException(ReservationError.PNR_NOT_FOUND, "No confirmed booking has this PNR.");
    }

    /** Runs after the failed transaction rolled back: which of the chosen seats are taken right now. */
    private ApiException seatsTaken(BookingCommand cmd) {
        if (cmd.mode() == AllocationMode.AUTO) {
            return new ApiException(ReservationError.NOT_ENOUGH_SEATS,
                    "Seats in this class are being booked very quickly right now. Please try again.");
        }
        List<String> taken = inventory.journey(cmd.trainNumber(), cmd.fromCode(), cmd.toCode(), cmd.journeyDate())
                .map(journey -> {
                    List<Long> seatIds = inventory.seatsByLabel(journey.runId(),
                                    cmd.passengers().stream().map(BookingCommand.Passenger::coachCode).toList(),
                                    cmd.passengers().stream().map(BookingCommand.Passenger::seatNo).toList())
                            .stream().map(SeatRef::seatId).toList();
                    return inventory.occupied(journey.runId(), journey.fromSeq(), journey.toSeq(), seatIds);
                })
                .orElse(List.of());
        String detail = taken.isEmpty()
                ? "A chosen seat was taken a moment ago. Please choose again."
                : "Already taken for your journey: " + String.join(", ", taken) + ". Choose other seats.";
        return new ApiException(ReservationError.SEAT_UNAVAILABLE, detail, Map.of("seats", taken));
    }
}
