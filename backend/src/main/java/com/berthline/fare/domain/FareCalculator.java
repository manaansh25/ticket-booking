package com.berthline.fare.domain;

import com.berthline.fare.FareApi.FareQuote;
import com.berthline.fare.FareApi.FareRequest;
import com.berthline.fare.FareApi.PassengerFare;
import com.berthline.shared.error.ApiException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Pure fare arithmetic, per passenger:
 * <pre>
 * chargeable km = max(distance, class minimum)
 * base          = sum over distance slabs of (km in slab x rate)        (children: child share, not in Tatkal)
 * + reservation charge
 * + superfast charge                       (superfast-type trains only)
 * + Tatkal charge = clamp(base x pct, min, max)   (Tatkal quota only)
 * + GST = gst% of everything above
 * total rounded to the nearest whole rupee
 * </pre>
 */
public final class FareCalculator {

    /** Categories that pay the superfast charge. */
    public static final Set<String> SUPERFAST_CATEGORIES = Set.of("SUPERFAST", "RAJDHANI", "SHATABDI", "DURONTO");

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private FareCalculator() {
    }

    public static FareQuote quote(FareRules rules, FareRequest request) {
        FareRules.ClassRate rate = rules.classes().get(request.travelClass());
        if (rate == null) {
            throw notConfigured("No fare is configured for class " + request.travelClass() + ".");
        }
        boolean tatkal = "TATKAL".equals(request.quota());
        if (tatkal && rate.tatkal() == null) {
            throw notConfigured("Tatkal is not available in class " + request.travelClass() + ".");
        }
        int chargeableKm = Math.max(request.distanceKm(), rate.minChargeableKm());
        BigDecimal adultBase = base(rate.slabs(), chargeableKm);
        BigDecimal superfast = SUPERFAST_CATEGORIES.contains(request.trainCategory()) ? rate.superfastCharge() : zero();

        List<PassengerFare> passengers = new ArrayList<>();
        BigDecimal total = zero();
        for (int age : request.passengerAges()) {
            // Tatkal has no child concession: children pay the adult fare.
            boolean child = !tatkal && age >= rules.childAgeFrom() && age <= rules.childAgeTo();
            BigDecimal base = child ? percent(adultBase, rules.childBasePct()) : adultBase;
            BigDecimal tatkalCharge = tatkal ? clamp(percent(base, rate.tatkal().pctOfBase()),
                    rate.tatkal().minCharge(), rate.tatkal().maxCharge()) : zero();
            BigDecimal taxable = base.add(rate.reservationCharge()).add(superfast).add(tatkalCharge);
            BigDecimal gst = percent(taxable, rate.gstPct());
            BigDecimal passengerTotal = taxable.add(gst).setScale(0, RoundingMode.HALF_UP).setScale(2);
            passengers.add(new PassengerFare(age, child, base, money(rate.reservationCharge()), money(superfast),
                    tatkalCharge, gst, passengerTotal));
            total = total.add(passengerTotal);
        }
        return new FareQuote(rules.id(), rules.name(), chargeableKm, passengers, total);
    }

    private static BigDecimal base(List<FareRules.Slab> slabs, int km) {
        BigDecimal sum = BigDecimal.ZERO;
        int covered = 0;
        for (FareRules.Slab slab : slabs) {
            if (slab.fromKm() != covered) {
                throw notConfigured("The distance slabs have a gap at " + covered + " km.");
            }
            int inSlab = Math.min(km, slab.toKm()) - slab.fromKm();
            if (inSlab > 0) {
                sum = sum.add(slab.ratePerKm().multiply(BigDecimal.valueOf(inSlab)));
            }
            covered = slab.toKm();
            if (covered >= km) {
                return money(sum);
            }
        }
        throw notConfigured("No fare is configured for " + km + " km.");
    }

    private static BigDecimal percent(BigDecimal amount, BigDecimal pct) {
        return money(amount.multiply(pct).divide(HUNDRED, 4, RoundingMode.HALF_UP));
    }

    private static BigDecimal clamp(BigDecimal value, BigDecimal min, BigDecimal max) {
        return money(value.max(min).min(max));
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2);
    }

    private static ApiException notConfigured(String detail) {
        return new ApiException(FareError.FARE_NOT_CONFIGURED, detail);
    }
}
