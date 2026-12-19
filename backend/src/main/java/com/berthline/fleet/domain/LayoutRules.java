package com.berthline.fleet.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** What a layout must satisfy before it can be activated. Returns every problem found. */
public final class LayoutRules {

    private LayoutRules() {
    }

    public static List<String> check(TravelClass travelClass, int gridRows, int gridCols, List<LayoutSeatDraft> seats) {
        List<String> issues = new ArrayList<>();
        if (seats.isEmpty()) {
            issues.add("A layout needs at least one seat.");
            return issues;
        }
        Set<Integer> numbers = new HashSet<>();
        Set<String> cells = new HashSet<>();
        for (LayoutSeatDraft seat : seats) {
            String where = "Seat " + seat.seatNo();
            if (seat.seatNo() < 1) {
                issues.add(where + ": seat numbers start at 1.");
            }
            if (!numbers.add(seat.seatNo())) {
                issues.add(where + ": the number is used twice.");
            }
            if (!travelClass.berthTypes().contains(seat.berthType())) {
                issues.add(where + ": " + seat.berthType().label().toLowerCase() + " is not a berth type of "
                        + travelClass.label() + ".");
            }
            if (seat.gridRow() < 0 || seat.gridRow() >= gridRows || seat.gridCol() < 0 || seat.gridCol() >= gridCols) {
                issues.add(where + ": its position is outside the " + gridRows + " x " + gridCols + " grid.");
            } else if (!cells.add(seat.gridRow() + ":" + seat.gridCol())) {
                issues.add(where + ": shares its grid position with another seat.");
            }
            if (seat.racCapable() && seat.berthType() != BerthType.SL) {
                issues.add(where + ": only side lower berths can be RAC berths.");
            }
        }
        return issues;
    }
}
