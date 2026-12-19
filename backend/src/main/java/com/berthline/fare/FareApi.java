package com.berthline.fare;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** What other modules may ask the fare module. Fares are a simulation, not Indian Railways fares. */
public interface FareApi {

    /**
     * @param travelClass   class code, e.g. "3A"
     * @param quota         "GENERAL" or "TATKAL"
     * @param trainCategory e.g. "RAJDHANI"; decides whether the superfast charge applies
     * @param distanceKm    distance actually travelled (before the class minimum is applied)
     * @param journeyDate   picks the rule set in force
     * @param passengerAges one entry per passenger, in passenger order
     */
    record FareRequest(String travelClass, String quota, String trainCategory, int distanceKm, LocalDate journeyDate,
            List<Integer> passengerAges) {
    }

    record PassengerFare(int age, boolean child, BigDecimal baseFare, BigDecimal reservationCharge,
            BigDecimal superfastCharge, BigDecimal tatkalCharge, BigDecimal gst, BigDecimal total) {
    }

    record FareQuote(long ruleSetId, String ruleSetName, int chargeableKm, List<PassengerFare> passengers,
            BigDecimal total) {
    }

    /** @throws com.berthline.shared.error.ApiException with code FARE_NOT_CONFIGURED if no rule covers the request */
    FareQuote quote(FareRequest request);
}
