package com.berthline.inventory.application;

import com.berthline.inventory.InventoryApi;
import com.berthline.inventory.SeatConflictException;
import com.berthline.inventory.infrastructure.AllocationStore;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class InventoryApiService implements InventoryApi {

    /** PostgreSQL's error for a violated exclusion constraint (the no-overlap rule). */
    private static final String EXCLUSION_VIOLATION = "23P01";

    private final AllocationStore store;
    private final SeatEvents events;

    InventoryApiService(AllocationStore store, SeatEvents events) {
        this.store = store;
        this.events = events;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<JourneyRef> journey(String trainNumber, String fromCode, String toCode, LocalDate journeyDate) {
        return store.journey(trainNumber, fromCode, toCode, journeyDate);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SeatRef> seatsByLabel(long runId, List<String> coachCodes, List<Integer> seatNumbers) {
        return store.seatsByLabel(runId, coachCodes, seatNumbers);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SeatRef> freeSeats(long runId, String travelClass, String quota, int fromSeq, int toSeq) {
        return store.freeSeats(runId, travelClass, quota, fromSeq, toSeq);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockClassQuota(long runId, String travelClass, String quota) {
        store.lockClassQuota(runId, travelClass, quota);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(JourneyRef journey, String quota, long bookingId, List<SeatClaim> claims, Instant expiresAt) {
        // Always insert in seat-id order: two bookings wanting overlapping seats then queue up instead of deadlocking.
        List<SeatClaim> ordered = claims.stream().sorted(Comparator.comparingLong(SeatClaim::seatId)).toList();
        store.expireStaleHolds(journey.runId(), ordered.stream().map(SeatClaim::seatId).toList());
        try {
            store.insertHolds(journey, quota, bookingId, ordered, expiresAt);
            events.seatsChanged(bookingId);
        } catch (DataIntegrityViolationException ex) {
            if (isExclusionViolation(ex)) {
                throw new SeatConflictException(ex);
            }
            throw ex;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public int capacity(long runId, String travelClass, String quota) {
        return store.capacity(runId, travelClass, quota);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RacPlace> freeRacPlaces(long runId, String travelClass, String quota, int fromSeq, int toSeq) {
        return store.freeRacPlaces(runId, travelClass, quota, fromSeq, toSeq);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Numbers takeNumbers(long runId, String travelClass, String quota, int racCount, int wlCount) {
        return store.takeNumbers(runId, travelClass, quota, racCount, wlCount);
    }

    @Override
    @Transactional(readOnly = true)
    public int waitingCount(long runId, String travelClass, String quota) {
        return store.waitingCount(runId, travelClass, quota);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void addToWaitlist(JourneyRef journey, String travelClass, String quota, long bookingId, List<WaitClaim> claims) {
        if (!claims.isEmpty()) {
            store.addToWaitlist(journey, travelClass, quota, bookingId, claims);
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int confirm(long bookingId) {
        int confirmed = store.confirm(bookingId);
        events.seatsChanged(bookingId);
        return confirmed;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int extendHolds(long bookingId, Instant until) {
        return store.extendHolds(bookingId, until);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int expire(long bookingId) {
        int ended = store.endHolds(bookingId, "EXPIRED");
        events.seatsChanged(bookingId);
        return ended;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int release(long bookingId) {
        int ended = store.endHolds(bookingId, "RELEASED");
        events.seatsChanged(bookingId);
        return ended;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int cancelPassengers(long bookingId, Collection<Long> bookingPassengerIds) {
        int ended = store.cancelPassengers(bookingId, bookingPassengerIds);
        events.seatsChanged(bookingId);
        return ended;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<PromotionCandidate> promotionCandidates(long runId, String travelClass, String quota) {
        return store.promotionCandidates(runId, travelClass, quota);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<SeatRef> promoteRacToSeat(long runId, long bookingPassengerId, List<SeatRef> seats) {
        Optional<long[]> rac = store.lockActiveRac(bookingPassengerId);
        if (rac.isEmpty() || seats.isEmpty()) {
            return Optional.empty();
        }
        long[] place = rac.get();
        // The RAC place must end first: a passenger has one active place at a time (unique index).
        store.setAllocationStatus(place[0], "PROMOTED");
        Optional<SeatRef> taken = placeFirst(runId, place[1], bookingPassengerId, (int) place[2], (int) place[3], seats);
        if (taken.isEmpty()) {
            // Nobody can have taken the RAC place meanwhile: allocations of this class wait for the caller's lock,
            // and RAC berths cannot be chosen by hand.
            store.setAllocationStatus(place[0], "CONFIRMED");
            return Optional.empty();
        }
        events.seatsChanged(place[1]);
        return taken;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<SeatRef> promoteWaitingToSeat(long runId, long bookingPassengerId, List<SeatRef> seats) {
        Optional<long[]> entry = store.lockWaiting(bookingPassengerId);
        if (entry.isEmpty()) {
            return Optional.empty();
        }
        long[] e = entry.get();
        Optional<SeatRef> taken = placeFirst(runId, e[1], bookingPassengerId, (int) e[2], (int) e[3], seats);
        taken.ifPresent(s -> {
            store.setWaitlistStatus(e[0], "PROMOTED");
            events.seatsChanged(e[1]);
        });
        return taken;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RacPlace> promoteWaitingToRac(long runId, long bookingPassengerId, List<RacPlace> places) {
        Optional<long[]> entry = store.lockWaiting(bookingPassengerId);
        if (entry.isEmpty()) {
            return Optional.empty();
        }
        long[] e = entry.get();
        for (RacPlace place : places) {
            if (store.insertConfirmed(runId, e[1], bookingPassengerId, (int) e[2], (int) e[3], place.seat(), place.slot())) {
                store.setWaitlistStatus(e[0], "PROMOTED");
                events.seatsChanged(e[1]);
                return Optional.of(place);
            }
        }
        return Optional.empty();
    }

    private Optional<SeatRef> placeFirst(long runId, long bookingId, long passengerId, int fromSeq, int toSeq, List<SeatRef> seats) {
        for (SeatRef seat : seats) {
            if (store.insertConfirmed(runId, bookingId, passengerId, fromSeq, toSeq, seat, 1)) {
                return Optional.of(seat);
            }
        }
        return Optional.empty();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Integer> waitlistPositions(long bookingId) {
        return store.waitlistPositions(bookingId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> occupied(long runId, int fromSeq, int toSeq, Collection<Long> seatIds) {
        return store.occupied(runId, fromSeq, toSeq, seatIds);
    }

    @Override
    public Instant databaseNow() {
        return store.databaseNow();
    }

    private static boolean isExclusionViolation(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && EXCLUSION_VIOLATION.equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }
}
