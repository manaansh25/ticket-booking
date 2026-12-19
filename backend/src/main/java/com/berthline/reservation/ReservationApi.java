package com.berthline.reservation;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * What the payment module may ask the reservation module. Every method that changes a booking must be
 * called inside the caller's transaction and locks the booking row first (lock order: booking, then payment).
 */
public interface ReservationApi {

    /** The booking a payment is for: who owns it, what to charge, until when its seats are held. */
    record PaymentTarget(long bookingId, UUID bookingRef, long userId, BigDecimal amount, Instant holdExpiresAt) {
    }

    /** CONFIRMED, or NOT_CONFIRMABLE when the seats were no longer held (the money must be refunded). */
    enum ConfirmResult { CONFIRMED, NOT_CONFIRMABLE }

    /**
     * Locks the owner's booking and readies it for payment: LOCKED moves to PAYMENT_PENDING and its seat
     * hold is extended (once) to at least {@code grace} from now. A booking already PAYMENT_PENDING is
     * returned as it is. Any other state, an expired hold or someone else's booking is refused.
     */
    PaymentTarget startPayment(long userId, UUID bookingRef, Duration grace);

    /** Locks the booking row until the caller's transaction ends. */
    void lock(long bookingId);

    /** Confirms a paid booking if its holds are still live; otherwise the booking ends as EXPIRED. */
    ConfirmResult confirmPaid(long bookingId);

    /** The payment failed (or timed out): an unconfirmed booking gives its seats back. */
    void paymentFailed(long bookingId, boolean timedOut);

    /** The booking id behind a reference, if the user owns it. */
    Optional<Long> ownedBookingId(long userId, UUID bookingRef);
}
