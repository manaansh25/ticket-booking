package com.berthline.payment;

import java.math.BigDecimal;
import java.util.UUID;

/** Facts the payment module announces, inside the transaction that recorded them. */
public final class PaymentEvents {

    private PaymentEvents() {
    }

    /** Money went back to the payer through the (simulated) gateway. */
    public record RefundProcessed(long bookingId, long userId, UUID refundRef, BigDecimal amount, String reason) {
    }
}
