package com.berthline.reservation.domain;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * A booking's lifecycle. The allowed moves are listed in one place, and every status change goes
 * through {@link #canMoveTo}.
 * <pre>
 * LOCKED ──pay──> PAYMENT_PENDING ──success──> CONFIRMED ──cancel some──> PARTIALLY_CANCELLED ──> CANCELLED
 *    │                 │   └──failure──> PAYMENT_FAILED          └──────────cancel all──────────────────^
 *    └──expiry / released by user──> EXPIRED <──expiry / timeout──┘
 * </pre>
 */
public enum BookingStatus {
    LOCKED, PAYMENT_PENDING, CONFIRMED, PAYMENT_FAILED, EXPIRED, CANCELLED, PARTIALLY_CANCELLED;

    private static final Map<BookingStatus, Set<BookingStatus>> ALLOWED = Map.of(
            LOCKED, EnumSet.of(PAYMENT_PENDING, EXPIRED),
            PAYMENT_PENDING, EnumSet.of(CONFIRMED, PAYMENT_FAILED, EXPIRED),
            CONFIRMED, EnumSet.of(PARTIALLY_CANCELLED, CANCELLED),
            PARTIALLY_CANCELLED, EnumSet.of(PARTIALLY_CANCELLED, CANCELLED),
            PAYMENT_FAILED, EnumSet.noneOf(BookingStatus.class),
            EXPIRED, EnumSet.noneOf(BookingStatus.class),
            CANCELLED, EnumSet.noneOf(BookingStatus.class));

    public boolean canMoveTo(BookingStatus next) {
        return ALLOWED.get(this).contains(next);
    }

    /** Seats are held (not yet confirmed) in these states. */
    public boolean holdsSeats() {
        return this == LOCKED || this == PAYMENT_PENDING;
    }

    public boolean isFinal() {
        return ALLOWED.get(this).isEmpty();
    }
}
