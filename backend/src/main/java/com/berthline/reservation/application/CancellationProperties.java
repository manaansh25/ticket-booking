package com.berthline.reservation.application;

import com.berthline.reservation.domain.CancellationPolicy;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code berthline.cancellation}: SIMULATED cancellation charges (see {@link CancellationPolicy}).
 *
 * @param clerkage           charged per RAC or waiting-list passenger
 * @param flatCharges        per confirmed passenger, by class, when cancelling 48 hours or more ahead
 * @param pctUnder48h        percentage of the fare charged 12 to 48 hours ahead
 * @param pctUnder12h        percentage of the fare charged under 12 hours ahead
 * @param noRefundUnderHours below this many hours ahead, confirmed passengers get nothing back
 */
@ConfigurationProperties("berthline.cancellation")
public record CancellationProperties(BigDecimal clerkage, Map<String, BigDecimal> flatCharges, BigDecimal pctUnder48h,
        BigDecimal pctUnder12h, int noRefundUnderHours) {

    CancellationPolicy policy() {
        Map<String, BigDecimal> byClass = flatCharges.entrySet().stream()
                .collect(Collectors.toMap(e -> e.getKey().toUpperCase(Locale.ROOT), Map.Entry::getValue));
        return new CancellationPolicy(clerkage, byClass, pctUnder48h, pctUnder12h, noRefundUnderHours);
    }
}
