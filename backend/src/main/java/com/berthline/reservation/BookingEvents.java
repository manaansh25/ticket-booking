package com.berthline.reservation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Facts the reservation module announces. They are published inside the transaction that made the
 * change, so a plain {@code @EventListener} writes its own rows in that same transaction (they commit
 * or roll back together).
 */
public final class BookingEvents {

    private BookingEvents() {
    }

    /** A booking was confirmed and got its PNR. */
    public record BookingConfirmed(long bookingId, UUID bookingRef, long userId, String pnr, String trainNumber,
            String trainName, LocalDate journeyDate, String fromCode, String toCode) {
    }

    /**
     * Some or all passengers were cancelled. {@code refundAmount} is what the passenger gets back for this
     * cancellation (it may be zero).
     */
    public record BookingCancelled(long bookingId, UUID bookingRef, long userId, String pnr, long cancellationId,
            UUID cancellationRef, int passengersCancelled, boolean wholeBooking, BigDecimal refundAmount) {
    }

    /** A passenger moved up (RAC to CNF, or WL to RAC or CNF) after places were freed. */
    public record PassengerPromoted(long bookingId, UUID bookingRef, long userId, String pnr, int passengerOrdinal,
            String passengerName, String fromStatus, String toStatus, String coachCode, int seatNo) {
    }
}
