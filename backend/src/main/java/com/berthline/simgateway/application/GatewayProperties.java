package com.berthline.simgateway.application;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code berthline.gateway}: the SIMULATED gateway's own configuration.
 *
 * @param secret         HMAC-SHA256 key it signs callbacks with (at least 32 bytes), shared with the merchant
 * @param sessionTimeout a session nobody completes within this time ends as TIMED_OUT
 */
@ConfigurationProperties("berthline.gateway")
public record GatewayProperties(String secret, Duration sessionTimeout) {

    public GatewayProperties {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("berthline.gateway.secret must be at least 32 bytes. Set GATEWAY_SECRET (see .env.example).");
        }
        if (sessionTimeout == null) {
            sessionTimeout = Duration.ofMinutes(10);
        }
    }
}
