package com.berthline.reservation.domain;

import com.berthline.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

public enum ReservationError implements ErrorCode {

    JOURNEY_NOT_FOUND(HttpStatus.NOT_FOUND, "No such journey"),
    BOOKING_NOT_OPEN(HttpStatus.CONFLICT, "Booking has not opened"),
    TRAIN_DEPARTED(HttpStatus.CONFLICT, "Train has already left"),
    RUN_NOT_BOOKABLE(HttpStatus.CONFLICT, "This run cannot be booked"),
    QUOTA_NOT_AVAILABLE(HttpStatus.UNPROCESSABLE_ENTITY, "Quota not available"),
    INVALID_SEATS(HttpStatus.BAD_REQUEST, "Seat choice is not valid"),
    SEAT_UNAVAILABLE(HttpStatus.CONFLICT, "Seat no longer available"),
    NOT_ENOUGH_SEATS(HttpStatus.CONFLICT, "Not enough seats"),
    BOOKING_NOT_FOUND(HttpStatus.NOT_FOUND, "Booking not found"),
    BOOKING_NOT_RELEASABLE(HttpStatus.CONFLICT, "Booking holds no seats to release"),
    HOLD_EXPIRED(HttpStatus.CONFLICT, "Seat hold expired"),
    BOOKING_NOT_PAYABLE(HttpStatus.CONFLICT, "Booking cannot be paid in its current state"),
    CLASS_NOT_ON_TRAIN(HttpStatus.UNPROCESSABLE_ENTITY, "No seats of this class and quota on this train"),
    TATKAL_NOT_OPEN(HttpStatus.CONFLICT, "Tatkal booking has not opened"),
    TATKAL_AUTO_ONLY(HttpStatus.BAD_REQUEST, "Tatkal seats are allocated automatically"),
    TATKAL_NOT_ELIGIBLE(HttpStatus.FORBIDDEN, "Account not allowed to book Tatkal"),
    TOO_MANY_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS, "Too many booking attempts"),
    BOOKING_NOT_CONFIRMABLE(HttpStatus.CONFLICT, "Booking cannot be confirmed in its current state"),
    BOOKING_NOT_CANCELLABLE(HttpStatus.CONFLICT, "Booking cannot be cancelled in its current state"),
    INVALID_PASSENGERS(HttpStatus.BAD_REQUEST, "Passenger selection is not valid"),
    PASSENGER_ALREADY_CANCELLED(HttpStatus.CONFLICT, "Passenger already cancelled"),
    TICKET_NOT_AVAILABLE(HttpStatus.CONFLICT, "No ticket for this booking"),
    PNR_NOT_FOUND(HttpStatus.NOT_FOUND, "PNR not found"),
    BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Too busy, try again");

    private final HttpStatus status;
    private final String title;

    ReservationError(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String title() {
        return title;
    }
}
