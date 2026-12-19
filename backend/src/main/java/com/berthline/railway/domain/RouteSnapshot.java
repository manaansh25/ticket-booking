package com.berthline.railway.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

/** A plain copy of a timetable for the audit trail. */
public record RouteSnapshot(Long id, Long trainId, int versionNo, RouteStatus status, List<DayOfWeek> runningDays,
        LocalDate effectiveFrom, LocalDate effectiveTo, int version, List<StopDraft> stops) {

    public static RouteSnapshot of(RouteVersion v) {
        return new RouteSnapshot(v.getId(), v.getTrainId(), v.getVersionNo(), v.getStatus(),
                RunningDays.toDays(v.getRunningDays()), v.getEffectiveFrom(), v.getEffectiveTo(),
                v.getVersion(), v.stopDrafts());
    }
}
