package com.berthline.reservation.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code berthline.booking}.
 *
 * @param holdDuration          how long chosen seats are held while the passenger checks out
 * @param maxPassengers         passengers per booking
 * @param waitlistLimit         waiting-list places per run, class and quota; beyond it bookings are refused
 * @param simulatedConfirmation allows confirming without payment (development and tests only, until payments exist)
 * @param tatkalAttemptsPerMinute Tatkal booking attempts allowed per user per minute (opening-minute rush protection)
 */
@ConfigurationProperties("berthline.booking")
public record BookingProperties(Duration holdDuration, int maxPassengers, int waitlistLimit, boolean simulatedConfirmation,
        int tatkalAttemptsPerMinute) {
}
