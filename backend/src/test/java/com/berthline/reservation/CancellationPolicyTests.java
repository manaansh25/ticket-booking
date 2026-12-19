package com.berthline.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.berthline.reservation.domain.CancellationPolicy;
import com.berthline.reservation.domain.CancellationPolicy.Charge;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CancellationPolicyTests {

    private final CancellationPolicy policy = new CancellationPolicy(new BigDecimal("60"),
            Map.of("SL", new BigDecimal("120"), "3A", new BigDecimal("180")), new BigDecimal("25"), new BigDecimal("50"), 4);

    private static BigDecimal rs(String amount) {
        return new BigDecimal(amount);
    }

    @Test
    void confirmedFarAheadPaysTheFlatCharge() {
        Charge c = policy.charge("CNF", "GENERAL", "SL", rs("500.00"), Duration.ofHours(72));
        assertThat(c.charge()).isEqualByComparingTo("120");
        assertThat(c.refund()).isEqualByComparingTo("380");
        assertThat(c.rule()).isEqualTo("FLAT_48H_OR_MORE");
    }

    @Test
    void exactlyFortyEightHoursStillCountsAsFarAhead() {
        assertThat(policy.charge("CNF", "GENERAL", "SL", rs("500.00"), Duration.ofHours(48)).rule()).isEqualTo("FLAT_48H_OR_MORE");
        assertThat(policy.charge("CNF", "GENERAL", "SL", rs("500.00"), Duration.ofHours(48).minusMinutes(1)).rule())
                .isEqualTo("PERCENT_12_TO_48H");
    }

    @Test
    void twelveToFortyEightHoursChargesAQuarterButAtLeastTheFlatCharge() {
        Charge big = policy.charge("CNF", "GENERAL", "3A", rs("1500.00"), Duration.ofHours(20));
        assertThat(big.charge()).isEqualByComparingTo("375");      // 25 % of 1500
        Charge small = policy.charge("CNF", "GENERAL", "3A", rs("400.00"), Duration.ofHours(20));
        assertThat(small.charge()).isEqualByComparingTo("180");    // 25 % would be 100, below the flat 180
    }

    @Test
    void underTwelveHoursChargesHalf() {
        Charge c = policy.charge("CNF", "GENERAL", "SL", rs("501.00"), Duration.ofHours(5));
        assertThat(c.charge()).isEqualByComparingTo("251");        // 250.50 rounded half up
        assertThat(c.refund()).isEqualByComparingTo("250");
        assertThat(c.rule()).isEqualTo("PERCENT_UNDER_12H");
    }

    @Test
    void underFourHoursNothingComesBack() {
        Charge c = policy.charge("CNF", "GENERAL", "SL", rs("500.00"), Duration.ofMinutes(239));
        assertThat(c.refund()).isEqualByComparingTo("0");
        assertThat(c.rule()).isEqualTo("NO_REFUND_UNDER_4H");
    }

    @Test
    void racAndWaitingPassengersLoseOnlyTheClerkage() {
        assertThat(policy.charge("RAC", "GENERAL", "SL", rs("500.00"), Duration.ofHours(1)).refund()).isEqualByComparingTo("440");
        assertThat(policy.charge("WL", "TATKAL", "SL", rs("700.00"), Duration.ofHours(1)).refund()).isEqualByComparingTo("640");
    }

    @Test
    void confirmedTatkalIsNotRefunded() {
        Charge c = policy.charge("CNF", "TATKAL", "SL", rs("700.00"), Duration.ofDays(1));
        assertThat(c.refund()).isEqualByComparingTo("0");
        assertThat(c.rule()).isEqualTo("TATKAL_CONFIRMED");
    }

    @Test
    void aChargeNeverExceedsTheFare() {
        assertThat(policy.charge("WL", "GENERAL", "SL", rs("40.00"), Duration.ofDays(3)).charge()).isEqualByComparingTo("40");
        assertThat(policy.charge("CNF", "GENERAL", "SL", rs("100.00"), Duration.ofDays(3)).refund()).isEqualByComparingTo("0");
    }

    @Test
    void cancelledPassengersCannotBeChargedAgain() {
        assertThatThrownBy(() -> policy.charge("CAN", "GENERAL", "SL", rs("100.00"), Duration.ofDays(3)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
