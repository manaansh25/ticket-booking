package com.berthline.inventory;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What other modules may ask the inventory module. The inventory module alone writes seat_allocation
 * and waitlist_entry; bookings go through {@link #hold}, {@link #addToWaitlist}, {@link #confirm},
 * {@link #expire} and {@link #release}.
 */
public interface InventoryApi {

    /** A bookable journey on one run, with the facts a booking snapshots. Times are local (India). */
    record JourneyRef(long runId, long compositionId, String trainNumber, String trainName, String trainCategory,
            LocalDate originDate, String runStatus, Instant bookingOpensAt, int fromSeq, int toSeq,
            long fromStationId, String fromCode, String fromName, long toStationId, String toCode, String toName,
            LocalDateTime departure, LocalDateTime arrival, int distanceKm) {
    }

    record SeatRef(long seatId, String coachCode, int coachPosition, int seatNo, String berthType, Integer bayNo,
            String cabinCode, String travelClass, String quota, boolean racBerth) {

        public String label() {
            return coachCode + "-" + seatNo;
        }
    }

    /** One free RAC place: a side lower berth and which of its two places (slot 1 or 2). */
    record RacPlace(SeatRef seat, int slot) {
    }

    /**
     * One place for one booking passenger: a confirmed seat (slot 1, not RAC) or an RAC place
     * ({@code rac} true, slot 1 or 2 on an RAC berth).
     */
    record SeatClaim(long seatId, long bookingPassengerId, int slot, boolean rac) {

        public SeatClaim(long seatId, long bookingPassengerId) {
            this(seatId, bookingPassengerId, 1, false);
        }
    }

    /** A waiting-list number for one booking passenger. */
    record WaitClaim(long bookingPassengerId, int wlNo) {
    }

    /** The first RAC and waiting-list numbers reserved by {@link #takeNumbers}. */
    record Numbers(int firstRac, int firstWl) {
    }

    /**
     * A booking passenger who may move up: on an RAC place now ({@code onRac}), or waiting. Listed in
     * promotion order: RAC passengers first (in the order their places were given), then the waiting
     * list by number.
     */
    record PromotionCandidate(long bookingId, long bookingPassengerId, boolean onRac, int fromSeq, int toSeq) {
    }

    Optional<JourneyRef> journey(String trainNumber, String fromCode, String toCode, LocalDate journeyDate);

    /** Seats of the run by coach code and seat number; unknown ones are simply absent from the result. */
    List<SeatRef> seatsByLabel(long runId, List<String> coachCodes, List<Integer> seatNumbers);

    /** Confirmable seats (no RAC berths) of a class and quota that are free for the whole segment. */
    List<SeatRef> freeSeats(long runId, String travelClass, String quota, int fromSeq, int toSeq);

    /** How many confirmable seats (no RAC berths) the run has in a class and quota; 0 means none at all. */
    int capacity(long runId, String travelClass, String quota);

    /** RAC places free for the whole segment, half-used berths first so RAC passengers pair up. */
    List<RacPlace> freeRacPlaces(long runId, String travelClass, String quota, int fromSeq, int toSeq);

    /**
     * Locks the run's class/quota row until the caller's transaction ends, so automatic allocations for
     * one class take turns. Must be called inside a transaction, before {@link #freeSeats}.
     */
    void lockClassQuota(long runId, String travelClass, String quota);

    /** Reserves consecutive RAC and waiting-list numbers. Call only while holding {@link #lockClassQuota}. */
    Numbers takeNumbers(long runId, String travelClass, String quota, int racCount, int wlCount);

    /** How many passengers are waiting on this run, class and quota. */
    int waitingCount(long runId, String travelClass, String quota);

    /**
     * Holds the places until {@code expiresAt}, all or nothing, inside the caller's transaction. Expired holds
     * on the same seats are cleared first.
     *
     * @throws SeatConflictException if any place is already held or booked for an overlapping segment;
     *                               the caller's transaction is then unusable and must roll back
     */
    void hold(JourneyRef journey, String quota, long bookingId, List<SeatClaim> claims, Instant expiresAt);

    void addToWaitlist(JourneyRef journey, String travelClass, String quota, long bookingId, List<WaitClaim> claims);

    /**
     * Turns a booking's holds into confirmed seats, only if every hold is still live (not expired by the
     * database clock). Returns how many were confirmed; the caller compares it with what it expects.
     */
    int confirm(long bookingId);

    /** Moves a booking's live holds to expire at {@code until} (only later, never earlier). */
    int extendHolds(long bookingId, Instant until);

    /** Ends everything an unconfirmed booking holds (seats and waiting-list entries) because time ran out. */
    int expire(long bookingId);

    /** Ends a booking's live holds and waiting-list entries because the passenger gave them back. */
    int release(long bookingId);

    /**
     * Ends the places of cancelled passengers: their seats or RAC places (only that passenger's range; other
     * passengers on the same berth are untouched) and their waiting-list entries. Returns how many ended.
     */
    int cancelPassengers(long bookingId, Collection<Long> bookingPassengerIds);

    /** RAC and waiting passengers of a run, class and quota, in promotion order (all bookings, any state). */
    List<PromotionCandidate> promotionCandidates(long runId, String travelClass, String quota);

    /**
     * Moves an RAC passenger to the first of {@code seats} that can still be taken (tried in order), giving up
     * their RAC place. If none can be taken they keep the RAC place. Call while holding {@link #lockClassQuota}.
     */
    Optional<SeatRef> promoteRacToSeat(long runId, long bookingPassengerId, List<SeatRef> seats);

    /** Gives a waiting passenger the first of {@code seats} that can still be taken; they leave the waiting list. */
    Optional<SeatRef> promoteWaitingToSeat(long runId, long bookingPassengerId, List<SeatRef> seats);

    /** Gives a waiting passenger the first of {@code places} that can still be taken (as RAC). */
    Optional<RacPlace> promoteWaitingToRac(long runId, long bookingPassengerId, List<RacPlace> places);

    /** Current waiting-list position (1 = next to be promoted) for each waiting passenger of a booking. */
    Map<Long, Integer> waitlistPositions(long bookingId);

    /** Labels ("S1-4") of the given seats that are held or booked for an overlapping segment right now. */
    List<String> occupied(long runId, int fromSeq, int toSeq, Collection<Long> seatIds);

    /** The database's clock: every hold expiry is measured against it. */
    Instant databaseNow();
}
