package com.berthline.inventory.infrastructure;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Creates and lists train runs. */
@Component
public class RunStore {

    public record RunRow(long id, String trainNumber, String trainName, LocalDate originDate, long routeVersionId,
            long compositionId, String status, Instant bookingOpensAt) {
    }

    private final JdbcTemplate jdbc;

    RunStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * One run per active train for every origin date in the range on which it runs and has both a
     * published timetable and a published composition. Existing runs are kept as they are, so this
     * is safe to repeat and to run on several instances at once. Booking opens {@code advanceDays}
     * before the origin date at 08:00 India time (a simulation setting).
     */
    public int generate(LocalDate from, LocalDate to, int advanceDays, OffsetDateTime now) {
        return jdbc.update("""
                INSERT INTO train_run (train_id, origin_date, route_version_id, composition_id, status, booking_opens_at, created_at)
                SELECT t.id, d.day, rv.id, c.id, 'SCHEDULED',
                       ((d.day - ?)::timestamp + time '08:00') AT TIME ZONE 'Asia/Kolkata', ?
                FROM generate_series(?::date, ?::date, interval '1 day') AS g(ts)
                CROSS JOIN LATERAL (SELECT g.ts::date AS day) d
                JOIN train t ON t.active
                JOIN route_version rv ON rv.train_id = t.id AND rv.status = 'PUBLISHED'
                     AND d.day >= rv.effective_from AND (rv.effective_to IS NULL OR d.day <= rv.effective_to)
                     AND (rv.running_days & (1 << (EXTRACT(ISODOW FROM d.day)::int - 1))) <> 0
                JOIN composition c ON c.train_id = t.id AND c.status = 'PUBLISHED'
                     AND d.day >= c.effective_from AND (c.effective_to IS NULL OR d.day <= c.effective_to)
                ON CONFLICT (train_id, origin_date) DO NOTHING""",
                advanceDays, now, from, to);
    }

    public List<RunRow> list(String trainNumber, LocalDate originDate, int limit) {
        return jdbc.query("""
                SELECT r.id, t.number, t.name, r.origin_date, r.route_version_id, r.composition_id, r.status, r.booking_opens_at
                FROM train_run r JOIN train t ON t.id = r.train_id
                WHERE (CAST(? AS varchar) IS NULL OR t.number = ?)
                  AND (CAST(? AS date) IS NULL OR r.origin_date = ?)
                ORDER BY r.origin_date, t.number
                LIMIT ?""",
                (rs, n) -> new RunRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class),
                        rs.getLong(5), rs.getLong(6), rs.getString(7), rs.getObject(8, OffsetDateTime.class).toInstant()),
                trainNumber, trainNumber, originDate, originDate, limit);
    }
}
