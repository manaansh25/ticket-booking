package com.berthline.reservation.application;

import com.berthline.reservation.domain.AllocationMode;
import java.time.LocalDate;
import java.util.List;

/**
 * A validated request to book. In MANUAL mode every passenger names a seat; in AUTO mode none does.
 * {@code confirmedOnly}: refuse rather than accept RAC or waiting-list places.
 */
public record BookingCommand(String trainNumber, String fromCode, String toCode, LocalDate journeyDate,
        String travelClass, String quota, AllocationMode mode, boolean confirmedOnly, List<Passenger> passengers) {

    public record Passenger(String name, int age, String gender, String berthPreference, String coachCode, Integer seatNo) {

        boolean hasSeat() {
            return coachCode != null || seatNo != null;
        }
    }
}
