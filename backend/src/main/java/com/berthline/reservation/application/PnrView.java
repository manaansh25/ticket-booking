package com.berthline.reservation.application;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Public PNR status. Names are masked; no account, contact or payment details are included.
 * {@code chartStatus} is always "NOT_PREPARED": charting is not simulated.
 */
public record PnrView(String pnr, BookingView.Train train, LocalDate journeyDate, LocalDateTime departure,
        LocalDateTime arrival, BookingView.Station from, BookingView.Station to, String travelClass, String quota,
        String bookingStatus, String chartStatus, List<Passenger> passengers) {

    public record Passenger(int number, String name, String bookingStatus, String currentStatus) {
    }
}
