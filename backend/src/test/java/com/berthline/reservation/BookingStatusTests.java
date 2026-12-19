package com.berthline.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import com.berthline.reservation.domain.BookingStatus;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Every possible status change, allowed or not. */
class BookingStatusTests {

    private static final Set<String> ALLOWED = Set.of(
            "LOCKED>PAYMENT_PENDING", "LOCKED>EXPIRED",
            "PAYMENT_PENDING>CONFIRMED", "PAYMENT_PENDING>PAYMENT_FAILED", "PAYMENT_PENDING>EXPIRED",
            "CONFIRMED>PARTIALLY_CANCELLED", "CONFIRMED>CANCELLED",
            "PARTIALLY_CANCELLED>PARTIALLY_CANCELLED", "PARTIALLY_CANCELLED>CANCELLED");

    @Test
    void exactlyTheDocumentedMovesAreAllowed() {
        for (BookingStatus from : BookingStatus.values()) {
            for (BookingStatus to : BookingStatus.values()) {
                assertThat(from.canMoveTo(to)).as(from + " -> " + to).isEqualTo(ALLOWED.contains(from + ">" + to));
            }
        }
    }

    @Test
    void finishedBookingsCannotChange() {
        assertThat(EnumSet.allOf(BookingStatus.class).stream().filter(BookingStatus::isFinal))
                .containsExactlyInAnyOrder(BookingStatus.PAYMENT_FAILED, BookingStatus.EXPIRED, BookingStatus.CANCELLED);
    }

    @Test
    void onlyUnpaidBookingsHoldSeats() {
        assertThat(EnumSet.allOf(BookingStatus.class).stream().filter(BookingStatus::holdsSeats))
                .containsExactlyInAnyOrder(BookingStatus.LOCKED, BookingStatus.PAYMENT_PENDING);
    }

}
