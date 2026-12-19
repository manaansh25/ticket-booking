package com.berthline.fleet.application;

import com.berthline.fleet.domain.CoachLayout;
import com.berthline.fleet.domain.FleetStatus;
import com.berthline.fleet.domain.LayoutSeatDraft;
import com.berthline.fleet.domain.TravelClass;
import java.util.List;

/** A layout as returned by the admin API. {@code issues} lists what still blocks activation. */
public record LayoutView(Long id, String code, String name, TravelClass travelClass, int gridRows, int gridCols,
        FleetStatus status, int version, int seatCount, List<LayoutSeatDraft> seats, List<String> issues) {

    /** One line in a list of layouts, without seats. */
    public record Summary(Long id, String code, String name, TravelClass travelClass, FleetStatus status, int seatCount,
            int version) {

        static Summary of(CoachLayout l) {
            return new Summary(l.getId(), l.getCode(), l.getName(), l.getTravelClass(), l.getStatus(), l.getSeatCount(),
                    l.getVersion());
        }
    }

    static LayoutView of(CoachLayout l, List<String> issues) {
        List<LayoutSeatDraft> seats = l.seatDrafts();
        return new LayoutView(l.getId(), l.getCode(), l.getName(), l.getTravelClass(), l.getGridRows(), l.getGridCols(),
                l.getStatus(), l.getVersion(), seats.size(), seats, issues);
    }
}
