package com.berthline.railway.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The rules a timetable must meet before it can be published. They compare stops with each
 * other, which the database's per-row checks cannot do. Returns every problem found, worded
 * for an administrator, rather than stopping at the first.
 */
public final class RouteRules {

    private RouteRules() {
    }

    public static List<String> check(List<StopDraft> stops) {
        List<String> issues = new ArrayList<>();
        if (stops.size() < 2) {
            issues.add("A route needs at least two stops.");
            return issues;
        }
        Set<String> seen = new HashSet<>();
        Integer previousMinute = null;
        Integer previousDistance = null;

        for (int i = 0; i < stops.size(); i++) {
            StopDraft stop = stops.get(i);
            String where = "Stop " + (i + 1) + " (" + stop.stationCode() + ")";
            boolean first = i == 0;
            boolean last = i == stops.size() - 1;

            if (!seen.add(stop.stationCode())) {
                issues.add(where + ": the station already appears earlier in the route.");
            }
            if ((stop.arrivalTime() == null) != (stop.arrivalDay() == null)
                    || (stop.departureTime() == null) != (stop.departureDay() == null)) {
                issues.add(where + ": each time needs its day, and each day its time.");
                continue;
            }
            if (first) {
                if (stop.arrivalTime() != null) {
                    issues.add(where + ": the first stop has no arrival time.");
                }
                if (stop.departureTime() == null) {
                    issues.add(where + ": the first stop needs a departure time.");
                } else if (stop.departureDay() != 0) {
                    issues.add(where + ": the train leaves its first stop on day 0.");
                }
                if (stop.distanceKm() != 0) {
                    issues.add(where + ": the first stop is at distance 0.");
                }
            } else if (last) {
                if (stop.arrivalTime() == null) {
                    issues.add(where + ": the last stop needs an arrival time.");
                }
                if (stop.departureTime() != null) {
                    issues.add(where + ": the last stop has no departure time.");
                }
            } else if (stop.arrivalTime() == null || stop.departureTime() == null) {
                issues.add(where + ": an intermediate stop needs both arrival and departure times.");
            }

            Integer arrival = stop.arrivalMinute();
            Integer departure = stop.departureMinute();
            if (arrival != null && departure != null && departure < arrival) {
                issues.add(where + ": departs before it arrives.");
            }
            Integer firstEvent = arrival != null ? arrival : departure;
            if (previousMinute != null && firstEvent != null && firstEvent < previousMinute) {
                issues.add(where + ": arrives before the train left the previous stop. Check the times and days.");
            }
            Integer lastEvent = departure != null ? departure : arrival;
            if (lastEvent != null) {
                previousMinute = lastEvent;
            }

            if (previousDistance != null && stop.distanceKm() < previousDistance) {
                issues.add(where + ": the distance is less than at the previous stop.");
            }
            previousDistance = stop.distanceKm();
        }
        return issues;
    }
}
