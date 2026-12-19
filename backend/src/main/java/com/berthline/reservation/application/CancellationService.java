package com.berthline.reservation.application;

import com.berthline.inventory.InventoryApi;
import com.berthline.reservation.BookingEvents;
import com.berthline.reservation.domain.Booking;
import com.berthline.reservation.domain.BookingPassenger;
import com.berthline.reservation.domain.BookingStatus;
import com.berthline.reservation.domain.CancellationPolicy;
import com.berthline.reservation.domain.ReservationError;
import com.berthline.reservation.infrastructure.BookingRepository;
import com.berthline.reservation.infrastructure.CancellationStore;
import com.berthline.reservation.infrastructure.CancellationStore.PassengerLine;
import com.berthline.reservation.infrastructure.StatusHistoryStore;
import com.berthline.shared.error.ApiException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cancels some or all passengers of a confirmed booking (docs/ARCHITECTURE.md §12.3). In one transaction:
 * the charges are worked out (simulated rules), only those passengers' places end (others on the same
 * berth are untouched), the freed places go to RAC and waiting passengers, and the refund is queued
 * (by the payment module, listening to {@link BookingEvents.BookingCancelled}).
 *
 * <p>Locks in the usual order: class/quota row, then the booking, then allocations.
 */
@Service
@EnableConfigurationProperties(CancellationProperties.class)
public class CancellationService {

    private final BookingRepository bookings;
    private final InventoryApi inventory;
    private final StatusHistoryStore history;
    private final CancellationStore cancellations;
    private final PromotionService promotion;
    private final BookingViews views;
    private final ApplicationEventPublisher events;
    private final CancellationPolicy policy;

    CancellationService(BookingRepository bookings, InventoryApi inventory, StatusHistoryStore history,
            CancellationStore cancellations, PromotionService promotion, BookingViews views, ApplicationEventPublisher events,
            CancellationProperties properties) {
        this.bookings = bookings;
        this.inventory = inventory;
        this.history = history;
        this.cancellations = cancellations;
        this.promotion = promotion;
        this.views = views;
        this.events = events;
        this.policy = properties.policy();
    }

    /** What a cancellation did, and the booking as it is now. */
    public record Result(BookingView.Cancellation cancellation, BookingView booking) {
    }

    /**
     * @param ordinals passengers to cancel (1-based, as on the ticket); empty means everyone not yet cancelled
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Result cancel(long userId, UUID ref, List<Integer> ordinals) {
        // Not loaded as an entity yet: it must be read for the first time under its lock, or a stale copy would be used.
        BookingRepository.ClassKey key = bookings.findClassKey(ref).filter(k -> k.getUserId().equals(userId))
                .orElseThrow(BookingService::notFound);
        inventory.lockClassQuota(key.getRunId(), key.getTravelClass(), key.getQuota());
        Booking booking = bookings.findByPublicRefForUpdate(ref).orElseThrow(BookingService::notFound);

        if (booking.getStatus() != BookingStatus.CONFIRMED && booking.getStatus() != BookingStatus.PARTIALLY_CANCELLED) {
            throw new ApiException(ReservationError.BOOKING_NOT_CANCELLABLE, "This booking is "
                    + booking.getStatus().name().toLowerCase().replace('_', ' ') + "; only confirmed bookings can be cancelled.");
        }
        Instant now = inventory.databaseNow();
        Instant departure = booking.getDepartureAt().atZone(BookingService.INDIA).toInstant();
        if (!now.isBefore(departure)) {
            throw new ApiException(ReservationError.TRAIN_DEPARTED,
                    "The train has already left " + booking.getBoardingName() + "; the booking can no longer be cancelled.");
        }
        List<BookingPassenger> chosen = choose(booking, ordinals);

        Duration before = Duration.between(now, departure);
        List<PassengerLine> lines = new ArrayList<>();
        BigDecimal fare = BigDecimal.ZERO;
        BigDecimal charge = BigDecimal.ZERO;
        for (BookingPassenger p : chosen) {
            CancellationPolicy.Charge c = policy.charge(p.getStatus(), booking.getQuota(), booking.getTravelClass(),
                    p.getFare(), before);
            lines.add(new PassengerLine(p.getId(), p.getOrdinal(), p.getStatus(), p.getFare(), c.charge(), c.refund(), c.rule()));
            fare = fare.add(p.getFare());
            charge = charge.add(c.charge());
        }
        BigDecimal refund = fare.subtract(charge);

        inventory.cancelPassengers(booking.getId(), chosen.stream().map(BookingPassenger::getId).toList());
        chosen.forEach(BookingPassenger::cancel);
        boolean whole = booking.getPassengers().stream().allMatch(BookingPassenger::isCancelled);
        BookingStatus next = whole ? BookingStatus.CANCELLED : BookingStatus.PARTIALLY_CANCELLED;
        BookingStatus previous = booking.moveTo(next, now);
        bookings.flush();
        history.record(booking.getId(), previous.name(), next.name(),
                whole ? "CANCELLED_BY_USER" : "PASSENGERS_CANCELLED_BY_USER", userId, now);

        UUID cancellationRef = UUID.randomUUID();
        BigDecimal hours = BigDecimal.valueOf(before.toMinutes()).divide(BigDecimal.valueOf(60), 2, RoundingMode.DOWN);
        long cancellationId = cancellations.insert(cancellationRef, booking.getId(), userId, hours, fare, charge, refund, now, lines);

        promotion.promote(booking.getRunId(), booking.getTravelClass(), booking.getQuota());

        events.publishEvent(new BookingEvents.BookingCancelled(booking.getId(), booking.getPublicRef(), booking.getUserId(),
                booking.getPnr(), cancellationId, cancellationRef, chosen.size(), whole, refund));

        BookingView view = views.detail(booking, now);
        BookingView.Cancellation done = view.cancellations().stream()
                .filter(c -> c.ref().equals(cancellationRef)).findFirst().orElseThrow();
        return new Result(done, view);
    }

    private static List<BookingPassenger> choose(Booking booking, List<Integer> ordinals) {
        if (ordinals == null || ordinals.isEmpty()) {
            List<BookingPassenger> remaining = booking.getPassengers().stream().filter(p -> !p.isCancelled()).toList();
            if (remaining.isEmpty()) {
                throw new ApiException(ReservationError.BOOKING_NOT_CANCELLABLE, "Every passenger is already cancelled.");
            }
            return remaining;
        }
        Set<Integer> seen = new HashSet<>();
        List<BookingPassenger> chosen = new ArrayList<>();
        for (Integer ordinal : ordinals) {
            if (ordinal == null || !seen.add(ordinal)) {
                throw new ApiException(ReservationError.INVALID_PASSENGERS, "Each passenger can be listed once.");
            }
            BookingPassenger p = booking.getPassengers().stream().filter(x -> x.getOrdinal() == ordinal).findFirst()
                    .orElseThrow(() -> new ApiException(ReservationError.INVALID_PASSENGERS,
                            "This booking has no passenger " + ordinal + ".", Map.of("passenger", ordinal)));
            if (p.isCancelled()) {
                throw new ApiException(ReservationError.PASSENGER_ALREADY_CANCELLED,
                        "Passenger " + ordinal + " is already cancelled.", Map.of("passenger", ordinal));
            }
            chosen.add(p);
        }
        return chosen;
    }
}
