package com.berthline.reservation.infrastructure;

import java.security.SecureRandom;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Ten-digit PNRs, random (so they cannot be guessed from one another) and unique: a number already in
 * use is drawn again. The unique constraint on booking.pnr stays the final guard; two transactions
 * drawing the same unused number at the same moment (odds about 1 in 9 billion) would make the later
 * one fail and roll back rather than share a PNR.
 */
@Component
public class PnrGenerator {

    private static final long LOWEST = 1_000_000_000L;
    private static final long COUNT = 9_000_000_000L;
    private static final int ATTEMPTS = 10;

    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate jdbc;

    PnrGenerator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public String next() {
        for (int i = 0; i < ATTEMPTS; i++) {
            String candidate = String.valueOf(LOWEST + random.nextLong(COUNT));
            Boolean taken = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM booking WHERE pnr = ?)", Boolean.class, candidate);
            if (!Boolean.TRUE.equals(taken)) {
                return candidate;
            }
        }
        throw new IllegalStateException("No unused PNR found after " + ATTEMPTS + " attempts");
    }
}
