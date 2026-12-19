package com.berthline.shared.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Business rules (Tatkal windows, cancellation charges) take this Clock instead of
 * calling {@code Instant.now()}, so tests can fix the time. Seat-hold expiry is
 * different: it uses database time (docs/ARCHITECTURE.md §8).
 */
@Configuration(proxyBeanMethods = false)
public class ClockConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
