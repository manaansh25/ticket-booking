package com.berthline.reservation.application;

import com.berthline.inventory.InventoryApi;
import com.berthline.inventory.InventoryApi.PromotionCandidate;
import com.berthline.inventory.InventoryApi.RacPlace;
import com.berthline.inventory.InventoryApi.SeatRef;
import com.berthline.reservation.BookingEvents;
import com.berthline.reservation.domain.AutoAllocator;
import com.berthline.reservation.domain.Booking;
import com.berthline.reservation.domain.BookingPassenger;
import com.berthline.reservation.domain.BookingStatus;
import com.berthline.reservation.infrastructure.BookingRepository;
import com.berthline.reservation.infrastructure.StatusHistoryStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves RAC and waiting passengers up when places are freed (simulated rules, docs/ARCHITECTURE.md §11):
 * RAC passengers first, in the order their RAC places were given, then the waiting list by number.
 * A passenger moves only if a place is free for their <em>whole</em> journey; a passenger who cannot
 * move does not block later ones whose shorter journey fits. Only passengers of confirmed (paid)
 * bookings move; an unpaid booking's waiting passengers keep their number until it is paid.
 *
 * <p>Runs under the run/class/quota lock, so it never races automatic allocation; a seat chosen by
 * hand at the same moment is simply skipped (the insert reports it taken and the next seat is tried).
 */
@Service
public class PromotionService {

    private static final Logger log = LoggerFactory.getLogger(PromotionService.class);

    private final InventoryApi inventory;
    private final BookingRepository bookings;
    private final StatusHistoryStore history;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate ownTransaction;

    PromotionService(InventoryApi inventory, BookingRepository bookings, StatusHistoryStore history,
            ApplicationEventPublisher events, PlatformTransactionManager tm) {
        this.inventory = inventory;
        this.bookings = bookings;
        this.history = history;
        this.events = events;
        this.ownTransaction = new TransactionTemplate(tm);
        // Also called after another transaction committed, so it must never join that one.
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Promotes whoever can move up. The caller's transaction must already hold the class/quota lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int promote(long runId, String travelClass, String quota) {
        int moved = 0;
        for (PromotionCandidate c : inventory.promotionCandidates(runId, travelClass, quota)) {
            Booking booking = bookings.findByIdForUpdate(c.bookingId()).orElse(null);
            if (booking == null || !(booking.getStatus() == BookingStatus.CONFIRMED
                    || booking.getStatus() == BookingStatus.PARTIALLY_CANCELLED)) {
                continue;
            }
            BookingPassenger p = booking.passenger(c.bookingPassengerId()).orElse(null);
            if (p == null || !(c.onRac() ? "RAC" : "WL").equals(p.getStatus())) {
                continue;
            }
            if (c.onRac() ? fromRac(booking, p, c) : fromWaitlist(booking, p, c)) {
                moved++;
            }
        }
        if (moved > 0) {
            bookings.flush();
            log.info("Promoted {} passenger(s) on run {} {} {}", moved, runId, travelClass, quota);
        }
        return moved;
    }

    /** Locks the class and promotes in a transaction of its own. */
    public int promoteInOwnTransaction(long runId, String travelClass, String quota) {
        Integer moved = ownTransaction.execute(tx -> {
            if (inventory.promotionCandidates(runId, travelClass, quota).isEmpty()) {
                return 0; // nobody to move: do not queue behind bookings for the lock
            }
            inventory.lockClassQuota(runId, travelClass, quota);
            return promote(runId, travelClass, quota);
        });
        return moved == null ? 0 : moved;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onSeatsFreed(SeatsFreed event) {
        try {
            promoteInOwnTransaction(event.runId(), event.travelClass(), event.quota());
        } catch (RuntimeException ex) {
            // Promotion runs again at the next cancellation or expiry on this class.
            log.warn("Promotion after freed seats on run {} failed: {}", event.runId(), ex.getMessage());
        }
    }

    private boolean fromRac(Booking booking, BookingPassenger p, PromotionCandidate c) {
        List<SeatRef> free = inventory.freeSeats(booking.getRunId(), booking.getTravelClass(), booking.getQuota(),
                c.fromSeq(), c.toSeq());
        if (free.isEmpty()) {
            return false;
        }
        Optional<SeatRef> seat = inventory.promoteRacToSeat(booking.getRunId(), p.getId(), preferred(free, p));
        seat.ifPresent(s -> moved(booking, p, "CNF", s));
        return seat.isPresent();
    }

    private boolean fromWaitlist(Booking booking, BookingPassenger p, PromotionCandidate c) {
        List<SeatRef> free = inventory.freeSeats(booking.getRunId(), booking.getTravelClass(), booking.getQuota(),
                c.fromSeq(), c.toSeq());
        Optional<SeatRef> seat = free.isEmpty() ? Optional.empty()
                : inventory.promoteWaitingToSeat(booking.getRunId(), p.getId(), preferred(free, p));
        if (seat.isPresent()) {
            moved(booking, p, "CNF", seat.get());
            return true;
        }
        List<RacPlace> places = inventory.freeRacPlaces(booking.getRunId(), booking.getTravelClass(), booking.getQuota(),
                c.fromSeq(), c.toSeq());
        if (places.isEmpty()) {
            return false;
        }
        Optional<RacPlace> place = inventory.promoteWaitingToRac(booking.getRunId(), p.getId(), places);
        place.ifPresent(pl -> moved(booking, p, "RAC", pl.seat()));
        return place.isPresent();
    }

    /** The seat the allocator would pick for this passenger first, then the others in order. */
    private static List<SeatRef> preferred(List<SeatRef> free, BookingPassenger p) {
        List<SeatRef> ordered = new ArrayList<>(free);
        AutoAllocator.choose(free, List.of(new AutoAllocator.Traveller(p.getAge(), p.getBerthPreference())))
                .map(List::getFirst)
                .ifPresent(best -> {
                    ordered.remove(best);
                    ordered.addFirst(best);
                });
        return ordered;
    }

    private void moved(Booking booking, BookingPassenger p, String to, SeatRef seat) {
        String from = p.getStatus();
        p.promote(to, seat.coachCode(), seat.seatNo(), seat.berthType());
        Instant now = inventory.databaseNow();
        booking.touch(now);
        history.record(booking.getId(), booking.getStatus().name(), booking.getStatus().name(),
                "PASSENGER_" + p.getOrdinal() + "_" + from + "_TO_" + to, null, now);
        events.publishEvent(new BookingEvents.PassengerPromoted(booking.getId(), booking.getPublicRef(), booking.getUserId(),
                booking.getPnr(), p.getOrdinal(), p.getName(), from, to, seat.coachCode(), seat.seatNo()));
    }
}
