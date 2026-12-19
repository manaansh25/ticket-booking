package com.berthline.inventory;

/** A requested seat is already taken for an overlapping part of the journey. */
public class SeatConflictException extends RuntimeException {

    public SeatConflictException(Throwable cause) {
        super("A requested seat is already held or booked for an overlapping journey", cause);
    }
}
