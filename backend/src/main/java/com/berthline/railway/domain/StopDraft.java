package com.berthline.railway.domain;

import java.time.LocalTime;

/**
 * One stop as entered or imported, before it is stored. Days count calendar days after the
 * train leaves its origin (0 = same day). Used by {@link RouteRules} for validation.
 */
public record StopDraft(
        String stationCode,
        LocalTime arrivalTime,
        Integer arrivalDay,
        LocalTime departureTime,
        Integer departureDay,
        int distanceKm,
        boolean boardingAllowed,
        boolean deboardingAllowed) {

    /** Minutes since midnight of the origin day, or null when there is no arrival. */
    Integer arrivalMinute() {
        return minute(arrivalTime, arrivalDay);
    }

    Integer departureMinute() {
        return minute(departureTime, departureDay);
    }

    private static Integer minute(LocalTime time, Integer day) {
        return time == null || day == null ? null : day * 1440 + time.getHour() * 60 + time.getMinute();
    }
}
