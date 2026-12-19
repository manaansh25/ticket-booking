package com.berthline.payment.application;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code berthline.payment}.
 *
 * @param holdGrace         when payment starts, the seat hold is extended (once) to at least this long from now
 * @param callbackSecret    HMAC key the gateway signs callbacks with (shared with it, at least 32 bytes)
 * @param callbackBaseUrl   where the gateway can reach this server; empty means http://localhost:{server port}
 * @param callbackTolerance callbacks whose timestamp is further than this from now are refused (replay protection)
 * @param reconcileAfter    an open payment with no news for this long is checked with the gateway
 * @param refundMaxAttempts a refund that failed this many times is left FAILED for an administrator
 */
@ConfigurationProperties("berthline.payment")
public record PaymentProperties(Duration holdGrace, String callbackSecret, String callbackBaseUrl,
        Duration callbackTolerance, Duration reconcileAfter, int refundMaxAttempts) {

    public PaymentProperties {
        if (callbackSecret == null || callbackSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("berthline.payment.callback-secret must be at least 32 bytes. Set GATEWAY_SECRET (see .env.example).");
        }
        holdGrace = holdGrace == null ? Duration.ofMinutes(3) : holdGrace;
        callbackTolerance = callbackTolerance == null ? Duration.ofMinutes(5) : callbackTolerance;
        reconcileAfter = reconcileAfter == null ? Duration.ofMinutes(1) : reconcileAfter;
        refundMaxAttempts = refundMaxAttempts <= 0 ? 5 : refundMaxAttempts;
    }
}
