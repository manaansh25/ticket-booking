package com.berthline.fleet.application;

import com.berthline.fleet.domain.FleetStatus;
import com.berthline.fleet.domain.TravelClass;
import java.time.LocalDate;
import java.util.List;

/**
 * A composition with per-coach seat counts. {@code issues} lists what blocks publishing (drafts only).
 */
public record CompositionView(Long id, Long trainId, String trainNumber, int versionNo, FleetStatus status,
        LocalDate effectiveFrom, LocalDate effectiveTo, int version, List<Coach> coaches, List<ClassTotal> totals,
        List<String> issues) {

    public record Coach(int position, String coachCode, TravelClass travelClass, Long layoutId, String layoutCode,
            int seats, int generalSeats, int tatkalSeats, int racBerths) {
    }

    public record ClassTotal(TravelClass travelClass, int coaches, int generalSeats, int tatkalSeats, int racBerths) {
    }

    public record Summary(Long id, int versionNo, FleetStatus status, LocalDate effectiveFrom, LocalDate effectiveTo,
            int coaches, int version) {
    }
}
