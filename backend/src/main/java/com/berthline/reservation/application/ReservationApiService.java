package com.berthline.reservation.application;

import com.berthline.inventory.InventoryApi;
import com.berthline.reservation.ReservationApi;
import com.berthline.reservation.domain.Booking;
import com.berthline.reservation.domain.BookingStatus;
import com.berthline.reservation.domain.ReservationError;
import com.berthline.reservation.infrastructure.BookingRepository;
import com.berthline.reservation.infrastructure.StatusHistoryStore;
import com.berthline.shared.error.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ReservationApiService implements ReservationApi {

    private final BookingRepository bookings;
    private final BookingService service;
    private final InventoryApi inventory;
    private final StatusHistoryStore history;

    ReservationApiService(BookingRepository bookings, BookingService service, InventoryApi inventory, StatusHistoryStore history) {
        this.bookings = bookings;
        this.service = service;
        this.inventory = inventory;
        this.history = history;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PaymentTarget startPayment(long userId, UUID bookingRef, Duration grace) {
        Booking booking = bookings.findByPublicRefForUpdate(bookingRef)
                .filter(b -> b.getUserId().equals(userId))
                .orElseThrow(BookingService::notFound);
        Instant now = inventory.databaseNow();
        if (!booking.getStatus().holdsSeats()) {
            throw new ApiException(ReservationError.BOOKING_NOT_PAYABLE,
                    "This booking is " + booking.getStatus().name().toLowerCase() + " and cannot be paid.");
        }
        if (!booking.getHoldExpiresAt().isAfter(now)) {
            throw new ApiException(ReservationError.HOLD_EXPIRED, "The seat hold has run out. Please book again.");
        }
        if (booking.getStatus() == BookingStatus.LOCKED) {
            // Extended once, when payment starts, so a passenger paying near the end of the hold is not cut off.
            Instant until = now.plus(grace);
            booking.extendHold(until, now);
            inventory.extendHolds(booking.getId(), booking.getHoldExpiresAt());
            BookingStatus previous = booking.moveTo(BookingStatus.PAYMENT_PENDING, now);
            bookings.flush();
            history.record(booking.getId(), previous.name(), BookingStatus.PAYMENT_PENDING.name(), "PAYMENT_STARTED", userId, now);
        }
        return new PaymentTarget(booking.getId(), booking.getPublicRef(), booking.getUserId(), booking.getFareTotal(),
                booking.getHoldExpiresAt());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(long bookingId) {
        bookings.findByIdForUpdate(bookingId).orElseThrow(BookingService::notFound);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ConfirmResult confirmPaid(long bookingId) {
        Booking booking = bookings.findByIdForUpdate(bookingId).orElseThrow(BookingService::notFound);
        if (!booking.getStatus().holdsSeats()) {
            return ConfirmResult.NOT_CONFIRMABLE;   // expired, failed or (impossible here) already confirmed
        }
        return service.confirm(booking, "PAYMENT_SUCCEEDED", null) == BookingService.ConfirmOutcome.CONFIRMED
                ? ConfirmResult.CONFIRMED
                : ConfirmResult.NOT_CONFIRMABLE;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void paymentFailed(long bookingId, boolean timedOut) {
        Booking booking = bookings.findByIdForUpdate(bookingId).orElseThrow(BookingService::notFound);
        if (booking.getStatus() != BookingStatus.PAYMENT_PENDING) {
            return; // nothing held any more (for example the hold had already expired)
        }
        Instant now = inventory.databaseNow();
        if (timedOut) {
            service.expire(booking, "PAYMENT_TIMED_OUT", null, now);
        } else {
            BookingStatus previous = booking.moveTo(BookingStatus.PAYMENT_FAILED, now);
            inventory.release(booking.getId());
            bookings.flush();
            history.record(booking.getId(), previous.name(), BookingStatus.PAYMENT_FAILED.name(), "PAYMENT_FAILED", null, now);
            service.seatsFreed(booking);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> ownedBookingId(long userId, UUID bookingRef) {
        return bookings.findByPublicRef(bookingRef).filter(b -> b.getUserId().equals(userId)).map(Booking::getId);
    }
}
