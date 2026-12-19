package com.berthline.reservation.infrastructure;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Append-only record of every booking status change. */
@Component
public class StatusHistoryStore {

    public record Entry(String fromStatus, String toStatus, String reason, Instant at) {
    }

    private final JdbcTemplate jdbc;

    StatusHistoryStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(long bookingId, String from, String to, String reason, Long actorId, Instant at) {
        jdbc.update("""
                INSERT INTO booking_status_history (booking_id, from_status, to_status, reason, actor_id, at)
                VALUES (?, ?, ?, ?, ?, ?)""", bookingId, from, to, reason, actorId, OffsetDateTime.ofInstant(at, ZoneOffset.UTC));
    }

    public List<Entry> of(long bookingId) {
        return jdbc.query("SELECT from_status, to_status, reason, at FROM booking_status_history WHERE booking_id = ? ORDER BY at, id",
                (rs, n) -> new Entry(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getObject(4, OffsetDateTime.class).toInstant()),
                bookingId);
    }
}
