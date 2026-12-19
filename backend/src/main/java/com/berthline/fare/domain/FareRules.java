package com.berthline.fare.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** One fare rule set as loaded from the database. */
public record FareRules(long id, String name, LocalDate effectiveFrom, LocalDate effectiveTo, int childAgeFrom,
        int childAgeTo, BigDecimal childBasePct, String notes, Map<String, ClassRate> classes) {

    /** Rates for one class. {@code tatkal} is null when the class has no Tatkal. Slabs are sorted by start. */
    public record ClassRate(String travelClass, int minChargeableKm, BigDecimal reservationCharge,
            BigDecimal superfastCharge, BigDecimal gstPct, List<Slab> slabs, Tatkal tatkal) {
    }

    /** Rate per km for distances in [fromKm, toKm). */
    public record Slab(int fromKm, int toKm, BigDecimal ratePerKm) {
    }

    public record Tatkal(BigDecimal pctOfBase, BigDecimal minCharge, BigDecimal maxCharge) {
    }
}
