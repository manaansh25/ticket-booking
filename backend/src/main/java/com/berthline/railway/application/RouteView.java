package com.berthline.railway.application;

import com.berthline.railway.domain.RouteStatus;
import com.berthline.railway.domain.RouteStop;
import com.berthline.railway.domain.RouteVersion;
import com.berthline.railway.domain.RunningDays;
import com.berthline.railway.domain.Train;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * A timetable as returned by the admin API, built inside the transaction so nothing is
 * lazily loaded later. {@code issues} lists what still blocks publishing (empty when ready).
 */
public record RouteView(
        Long id,
        Long trainId,
        String trainNumber,
        String trainName,
        int versionNo,
        RouteStatus status,
        List<DayOfWeek> runningDays,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        boolean distancesEstimated,
        boolean runningDaysAssumed,
        int version,
        List<Stop> stops,
        List<String> issues) {

    public record Stop(int seq, String stationCode, String stationName, LocalTime arrivalTime, Integer arrivalDay,
            LocalTime departureTime, Integer departureDay, int distanceKm, boolean boardingAllowed,
            boolean deboardingAllowed) {

        static Stop of(RouteStop s) {
            return new Stop(s.getSeq(), s.getStation().getCode(), s.getStation().getName(), s.getArrivalTime(),
                    s.getArrivalDay() == null ? null : s.getArrivalDay().intValue(), s.getDepartureTime(),
                    s.getDepartureDay() == null ? null : s.getDepartureDay().intValue(), s.getDistanceKm(),
                    s.isBoardingAllowed(), s.isDeboardingAllowed());
        }
    }

    /** One line in a train's list of timetables. */
    public record Summary(Long id, int versionNo, RouteStatus status, List<DayOfWeek> runningDays,
            LocalDate effectiveFrom, LocalDate effectiveTo, int version) {

        static Summary of(RouteVersion v) {
            return new Summary(v.getId(), v.getVersionNo(), v.getStatus(), RunningDays.toDays(v.getRunningDays()),
                    v.getEffectiveFrom(), v.getEffectiveTo(), v.getVersion());
        }
    }

    static RouteView of(RouteVersion v, Train train, List<String> issues) {
        return new RouteView(v.getId(), v.getTrainId(), train.getNumber(), train.getName(), v.getVersionNo(),
                v.getStatus(), RunningDays.toDays(v.getRunningDays()), v.getEffectiveFrom(), v.getEffectiveTo(),
                v.isDistancesEstimated(), v.isRunningDaysAssumed(), v.getVersion(),
                v.getStops().stream().map(Stop::of).toList(), issues);
    }
}
