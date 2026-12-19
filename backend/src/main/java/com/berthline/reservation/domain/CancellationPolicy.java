package com.berthline.reservation.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.Map;

/**
 * Cancellation charges (SIMULATED rules, configurable; modelled loosely on published railway practice,
 * not claimed to be current official rules). Per passenger, by their status at cancellation:
 * <ul>
 *   <li>RAC or waiting list: the fare minus a clerkage fee;</li>
 *   <li>confirmed Tatkal: no refund;</li>
 *   <li>confirmed, 48 hours or more before departure from the boarding station: a flat charge per class;</li>
 *   <li>12 to 48 hours: {@code pctUnder48h} of the fare (at least the flat charge);</li>
 *   <li>{@code noRefundUnderHours} to 12 hours: {@code pctUnder12h} of the fare (at least the flat charge);</li>
 *   <li>less than that: no refund.</li>
 * </ul>
 * A charge never exceeds the fare, and is rounded to whole rupees.
 */
public final class CancellationPolicy {

    public record Charge(BigDecimal charge, BigDecimal refund, String rule) {
    }

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final BigDecimal clerkage;
    private final Map<String, BigDecimal> flatCharges;
    private final BigDecimal pctUnder48h;
    private final BigDecimal pctUnder12h;
    private final int noRefundUnderHours;

    public CancellationPolicy(BigDecimal clerkage, Map<String, BigDecimal> flatCharges, BigDecimal pctUnder48h,
            BigDecimal pctUnder12h, int noRefundUnderHours) {
        this.clerkage = clerkage;
        this.flatCharges = Map.copyOf(flatCharges);
        this.pctUnder48h = pctUnder48h;
        this.pctUnder12h = pctUnder12h;
        this.noRefundUnderHours = noRefundUnderHours;
    }

    /**
     * @param status           the passenger's current status: CNF, RAC or WL
     * @param beforeDeparture  time left until the train leaves the boarding station (positive)
     */
    public Charge charge(String status, String quota, String travelClass, BigDecimal fare, Duration beforeDeparture) {
        if ("RAC".equals(status) || "WL".equals(status)) {
            return of(fare, clerkage, "CLERKAGE_" + status);
        }
        if (!"CNF".equals(status)) {
            throw new IllegalArgumentException("Cannot cancel a passenger whose status is " + status);
        }
        if ("TATKAL".equals(quota)) {
            return of(fare, fare, "TATKAL_CONFIRMED");
        }
        BigDecimal flat = flatCharges.get(travelClass);
        if (flat == null) {
            throw new IllegalStateException("No flat cancellation charge configured for class " + travelClass);
        }
        long minutes = beforeDeparture.toMinutes();
        if (minutes >= 48 * 60) {
            return of(fare, flat, "FLAT_48H_OR_MORE");
        }
        if (minutes >= 12 * 60) {
            return of(fare, flat.max(percent(fare, pctUnder48h)), "PERCENT_12_TO_48H");
        }
        if (minutes >= noRefundUnderHours * 60L) {
            return of(fare, flat.max(percent(fare, pctUnder12h)), "PERCENT_UNDER_12H");
        }
        return of(fare, fare, "NO_REFUND_UNDER_" + noRefundUnderHours + "H");
    }

    private static BigDecimal percent(BigDecimal fare, BigDecimal pct) {
        return fare.multiply(pct).divide(HUNDRED, 0, RoundingMode.HALF_UP);
    }

    private static Charge of(BigDecimal fare, BigDecimal charge, String rule) {
        BigDecimal c = charge.min(fare).setScale(0, RoundingMode.HALF_UP).setScale(2, RoundingMode.UNNECESSARY);
        if (c.compareTo(fare) > 0) {
            c = fare;   // rounding up must not push the charge above the fare
        }
        return new Charge(c, fare.subtract(c), rule);
    }
}
