package com.berthline;

import java.time.ZoneOffset;
import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of the Berthline modular monolith.
 * Each direct sub-package (shared, auth, railway, ...) is an application module;
 * boundaries are verified by {@code ModularityTests}.
 */
@SpringBootApplication
public class BerthlineApplication {

    public static void main(String[] args) {
        // The server always works in UTC, whatever the host OS zone. This keeps
        // timestamps consistent and avoids legacy zone ids (e.g. Windows reports
        // "Asia/Calcutta", which PostgreSQL 18 rejects). Local times are applied
        // only when presenting data (Asia/Kolkata in the UI / tickets).
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.UTC));
        SpringApplication.run(BerthlineApplication.class, args);
    }
}
