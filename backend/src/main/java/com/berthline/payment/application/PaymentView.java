package com.berthline.payment.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A payment attempt as its owner sees it. {@code checkoutPath} is where the (simulated) checkout lives. */
public record PaymentView(UUID paymentRef, UUID bookingRef, String status, BigDecimal amount, String currency,
        UUID gatewaySessionId, String checkoutPath, Instant holdExpiresAt, Instant createdAt, Instant completedAt) {

    public record RefundView(UUID refundRef, String reason, String status, BigDecimal amount, int attempts,
            Instant createdAt, Instant processedAt) {
    }

    /** Everything about the money for one booking. */
    public record History(UUID bookingRef, List<PaymentView> payments, List<RefundView> refunds) {
    }
}
