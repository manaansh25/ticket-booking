package com.berthline.reservation.application;

import com.berthline.reservation.domain.AllocationMode;
import com.berthline.reservation.domain.BookingStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * A booking as its owner sees it. {@code holdActive} is false once the hold time has passed, even
 * before the clean-up job has marked the booking EXPIRED.
 */
public record BookingView(UUID ref, String pnr, BookingStatus status, Instant holdExpiresAt, boolean holdActive,
        Train train, Station from, Station to, LocalDateTime departure, LocalDateTime arrival, LocalDate journeyDate,
        String travelClass, String quota, AllocationMode allocationMode, List<Passenger> passengers,
        BigDecimal fareTotal, JsonNode fare, Instant createdAt, Instant confirmedAt, Instant cancelledAt,
        List<StatusChange> history, List<Cancellation> cancellations) {

    /** One cancellation request: which passengers, and what was charged and refunded (simulated rules). */
    public record Cancellation(UUID ref, Instant at, BigDecimal hoursBeforeDeparture, BigDecimal fare, BigDecimal charge,
            BigDecimal refund, List<CancelledPassenger> passengers) {
    }

    public record CancelledPassenger(int ordinal, String statusBefore, BigDecimal fare, BigDecimal charge, BigDecimal refund,
            String rule) {
    }

    public record Train(String number, String name) {
    }

    public record Station(String code, String name) {
    }

    /**
     * {@code bookedStatus} is what the passenger got when booking; {@code status} is now. For a waiting
     * passenger, {@code waitlistPosition} is their current place in the queue (wlNo is the number given).
     */
    public record Passenger(int ordinal, String name, int age, String gender, String berthPreference, String bookedStatus,
            String status, String coachCode, Short seatNo, String berthType, Integer racNo, Integer wlNo,
            Integer waitlistPosition, BigDecimal fare) {
    }

    public record StatusChange(String from, String to, String reason, Instant at) {
    }

    /** One line in the booking history list. */
    public record Summary(UUID ref, String pnr, BookingStatus status, boolean holdActive, Train train, Station from,
            Station to, LocalDateTime departure, String travelClass, int passengers, BigDecimal fareTotal,
            Instant createdAt) {
    }
}
