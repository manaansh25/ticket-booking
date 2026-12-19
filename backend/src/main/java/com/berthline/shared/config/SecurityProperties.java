package com.berthline.shared.config;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings under {@code berthline.security}. Defaults are in application.yml. */
@ConfigurationProperties("berthline.security")
public record SecurityProperties(
        String jwtSecret,
        Duration accessTokenTtl,
        Duration refreshTokenTtl,
        boolean refreshCookieSecure,
        List<String> allowedOrigins,
        int loginMaxAttempts,
        Duration loginWindow) {

    public SecurityProperties {
        // Fail at startup rather than run with a guessable signing key.
        if (jwtSecret == null || jwtSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "berthline.security.jwt-secret must be at least 32 bytes. Set JWT_SECRET (see .env.example).");
        }
        allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }
}
