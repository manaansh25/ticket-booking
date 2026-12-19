package com.berthline.railway.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** The weekdays a train leaves its origin, stored as a bitmask: Monday = 1, Tuesday = 2 ... Sunday = 64. */
public final class RunningDays {

    public static final short EVERY_DAY = 127;

    private RunningDays() {
    }

    public static short of(Collection<DayOfWeek> days) {
        int mask = 0;
        for (DayOfWeek day : days) {
            mask |= bit(day);
        }
        return (short) mask;
    }

    public static List<DayOfWeek> toDays(short mask) {
        List<DayOfWeek> days = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            if ((mask & bit(day)) != 0) {
                days.add(day);
            }
        }
        return days;
    }

    public static boolean runsOn(short mask, LocalDate originDate) {
        return (mask & bit(originDate.getDayOfWeek())) != 0;
    }

    private static int bit(DayOfWeek day) {
        return 1 << (day.getValue() - 1);
    }
}
