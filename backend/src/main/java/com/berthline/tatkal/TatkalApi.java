package com.berthline.tatkal;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

/** Tatkal rules other modules may ask about. All values are simulation settings, not railway rules. */
public interface TatkalApi {

    /** The policy for a class group ("AC" for 1A, 2A, 3A, CC and EC; "NON_AC" for SL). */
    record Policy(String classGroup, int opensDaysBefore, LocalTime opensAt, int maxPassengers,
            boolean requiresVerifiedUser, boolean refundOnConfirmedCancel, boolean active, int version) {
    }

    Policy policyFor(String travelClass);

    /** When Tatkal booking opens for a run that leaves its origin on {@code originDate}. */
    Instant opensAt(String travelClass, LocalDate originDate);
}
