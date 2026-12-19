package com.berthline.reservation.application;

import com.berthline.reservation.domain.BookingPassenger;
import java.util.Arrays;
import java.util.stream.Collectors;

/** How statuses read on tickets and PNR status, in the usual railway style: "CNF/S4/23/LB", "RAC/7", "WL/12". */
final class PnrFormat {

    private PnrFormat() {
    }

    /** What the passenger got when booking (never changes). */
    static String booked(BookingPassenger p) {
        return switch (p.getBookedStatus()) {
            case "CNF" -> berth("CNF", p);
            case "RAC" -> "RAC/" + p.getRacNo();
            default -> "WL/" + p.getWlNo();
        };
    }

    /** Where the passenger stands now; for a waiting passenger, their current place in the queue if known. */
    static String current(BookingPassenger p, Integer waitlistPosition) {
        return switch (p.getStatus()) {
            case "CNF" -> berth("CNF", p);
            case "RAC" -> "RAC/" + p.getCoachCode() + "/" + p.getSeatNo();
            case "CAN" -> "CAN";
            default -> waitlistPosition == null ? "WL" : "WL/" + waitlistPosition;
        };
    }

    private static String berth(String status, BookingPassenger p) {
        return status + "/" + p.getCoachCode() + "/" + p.getSeatNo() + (p.getBerthType() == null ? "" : "/" + p.getBerthType());
    }

    /** "Asha Rao" becomes "A*** R***": enough to recognise a booking, not to learn who travels. */
    static String mask(String name) {
        return Arrays.stream(name.strip().split("\\s+"))
                .filter(w -> !w.isEmpty())
                .map(w -> w.codePoints().limit(1).collect(StringBuilder::new, StringBuilder::appendCodePoint,
                        StringBuilder::append) + "***")
                .collect(Collectors.joining(" "));
    }
}
