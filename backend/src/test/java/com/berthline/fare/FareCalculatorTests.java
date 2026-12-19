package com.berthline.fare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.berthline.fare.FareApi.FareQuote;
import com.berthline.fare.FareApi.FareRequest;
import com.berthline.fare.domain.FareCalculator;
import com.berthline.fare.domain.FareRules;
import com.berthline.shared.error.ApiException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Fare arithmetic on a small hand-made rule set, so every number can be checked by hand. */
class FareCalculatorTests {

    private static final FareRules RULES = new FareRules(1, "Test rules", LocalDate.of(2020, 1, 1), null, 5, 11,
            new BigDecimal("50"), null, Map.of(
                    "3A", new FareRules.ClassRate("3A", 300, money("40"), money("45"), new BigDecimal("5"),
                            List.of(new FareRules.Slab(0, 500, new BigDecimal("1.20")),
                                    new FareRules.Slab(500, 1000, new BigDecimal("1.00"))),
                            new FareRules.Tatkal(new BigDecimal("30"), money("300"), money("400"))),
                    "SL", new FareRules.ClassRate("SL", 200, money("20"), money("30"), BigDecimal.ZERO,
                            List.of(new FareRules.Slab(0, 1000, new BigDecimal("0.45"))), null)));

    @Test
    void baseFareFollowsTheTaperingSlabs() {
        // 700 km in 3A: 500 x 1.20 + 200 x 1.00 = 800.00
        FareQuote quote = quote("3A", "GENERAL", "EXPRESS", 700, 30);

        assertThat(quote.passengers().getFirst().baseFare()).isEqualByComparingTo("800.00");
        // 800 + 40 reservation = 840; GST 5% = 42; total 882
        assertThat(quote.passengers().getFirst().gst()).isEqualByComparingTo("42.00");
        assertThat(quote.total()).isEqualByComparingTo("882.00");
        assertThat(quote.chargeableKm()).isEqualTo(700);
    }

    @Test
    void shortJourneysPayTheClassMinimumDistance() {
        // 120 km in 3A is charged as 300 km: 360 + 40 = 400, GST 20 -> 420
        FareQuote quote = quote("3A", "GENERAL", "EXPRESS", 120, 30);

        assertThat(quote.chargeableKm()).isEqualTo(300);
        assertThat(quote.total()).isEqualByComparingTo("420.00");
    }

    @Test
    void superfastTrainsPayTheSuperfastCharge() {
        FareQuote quote = quote("3A", "GENERAL", "RAJDHANI", 700, 30);

        assertThat(quote.passengers().getFirst().superfastCharge()).isEqualByComparingTo("45.00");
        // 800 + 40 + 45 = 885; GST 44.25 -> 929.25 -> 929
        assertThat(quote.total()).isEqualByComparingTo("929.00");
    }

    @Test
    void childrenPayTheChildShareOfTheBaseFareOnly() {
        FareQuote quote = FareCalculator.quote(RULES,
                new FareRequest("SL", "GENERAL", "EXPRESS", 400, LocalDate.of(2027, 1, 1), List.of(35, 8)));

        // Adult: 400 x 0.45 = 180 + 20 = 200. Child: 90 + 20 = 110. No GST in SL.
        assertThat(quote.passengers().get(0).total()).isEqualByComparingTo("200.00");
        assertThat(quote.passengers().get(1).child()).isTrue();
        assertThat(quote.passengers().get(1).total()).isEqualByComparingTo("110.00");
        assertThat(quote.total()).isEqualByComparingTo("310.00");
    }

    @Test
    void tatkalAddsAClampedCharge() {
        // 30% of 800 = 240, raised to the 300 minimum. 800 + 40 + 300 = 1140; GST 57 -> 1197
        FareQuote quote = quote("3A", "TATKAL", "EXPRESS", 700, 30);

        assertThat(quote.passengers().getFirst().tatkalCharge()).isEqualByComparingTo("300.00");
        assertThat(quote.total()).isEqualByComparingTo("1197.00");

        // 999 km: base 500 x 1.20 + 499 x 1.00 = 1099; 30% = 329.70, inside the 300-400 limits
        FareQuote longer = quote("3A", "TATKAL", "EXPRESS", 999, 30);
        assertThat(longer.passengers().getFirst().tatkalCharge()).isBetween(money("300"), money("400"));
    }

    @Test
    void missingConfigurationIsReportedNotGuessed() {
        assertThatThrownBy(() -> quote("1A", "GENERAL", "EXPRESS", 500, 30))
                .isInstanceOf(ApiException.class).hasMessageContaining("class 1A");
        assertThatThrownBy(() -> quote("SL", "TATKAL", "EXPRESS", 500, 30))
                .isInstanceOf(ApiException.class).hasMessageContaining("Tatkal is not available");
        assertThatThrownBy(() -> quote("3A", "GENERAL", "EXPRESS", 1500, 30))
                .isInstanceOf(ApiException.class).hasMessageContaining("1500 km");
    }

    @Test
    void totalsAreWholeRupees() {
        assertThat(quote("3A", "GENERAL", "RAJDHANI", 701, 30).total().stripTrailingZeros().scale()).isLessThanOrEqualTo(0);
    }

    private static FareQuote quote(String travelClass, String quota, String category, int km, int age) {
        return FareCalculator.quote(RULES, new FareRequest(travelClass, quota, category, km, LocalDate.of(2027, 1, 1), List.of(age)));
    }

    private static BigDecimal money(String value) {
        return new BigDecimal(value).setScale(2);
    }
}
