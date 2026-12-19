package com.berthline.fleet.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Checks a list of coaches before it is saved into a composition. Returns every problem found. */
public final class CompositionRules {

    public record CoachPlan(String coachCode, String layoutCode, TravelClass travelClass, FleetStatus layoutStatus) {
    }

    private CompositionRules() {
    }

    public static List<String> check(List<CoachPlan> coaches) {
        List<String> issues = new ArrayList<>();
        if (coaches.isEmpty()) {
            issues.add("A composition needs at least one coach.");
        }
        Set<String> codes = new HashSet<>();
        for (CoachPlan coach : coaches) {
            String where = "Coach " + coach.coachCode();
            if (!codes.add(coach.coachCode())) {
                issues.add(where + ": the code is used twice.");
            }
            // A coach code is the class prefix followed by a number: B1 for 3A, S12 for Sleeper.
            Pattern expected = Pattern.compile("^" + coach.travelClass().coachPrefix() + "[0-9]{1,2}$");
            if (!expected.matcher(coach.coachCode()).matches()) {
                issues.add(where + ": " + coach.travelClass().label() + " coaches are numbered "
                        + coach.travelClass().coachPrefix() + "1, " + coach.travelClass().coachPrefix() + "2, ...");
            }
            if (coach.layoutStatus() != FleetStatus.ACTIVE) {
                issues.add(where + ": layout " + coach.layoutCode() + " is " + coach.layoutStatus().name().toLowerCase()
                        + "; only active layouts can be used.");
            }
        }
        return issues;
    }
}
