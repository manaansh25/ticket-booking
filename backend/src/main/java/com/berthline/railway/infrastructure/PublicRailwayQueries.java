package com.berthline.railway.infrastructure;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Read-only SQL behind the public endpoints. Only published timetables and active rows are visible. */
@Component
public class PublicRailwayQueries {

    public record StationRow(long id, String code, String name, String state) {
    }

    public record SearchRow(String trainNumber, String trainName, String category, long routeId, short runningDays,
            boolean distancesEstimated, boolean runningDaysAssumed, Long sourceId,
            LocalTime departureTime, int departureDay, LocalTime arrivalTime, int arrivalDay,
            int fromKm, int toKm, LocalDate originDate) {
    }

    public record SourceRow(long id, String name, String url, String license, String notes) {
    }

    private final JdbcTemplate jdbc;

    PublicRailwayQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Stations served by at least one published timetable, best matches first:
     * exact code, then code prefix, then name prefix, then name containing the text.
     */
    public List<StationRow> suggestStations(String query, int limit) {
        String upper = query.strip().toUpperCase();
        String lower = query.strip().toLowerCase();
        String escaped = lower.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return jdbc.query("""
                SELECT s.id, s.code, s.name, s.state FROM station s
                WHERE s.active
                  AND (s.code LIKE ? ESCAPE '\\' OR lower(s.name) LIKE ? ESCAPE '\\')
                  AND EXISTS (SELECT 1 FROM route_stop rs JOIN route_version v ON v.id = rs.route_version_id
                              WHERE rs.station_id = s.id AND v.status = 'PUBLISHED')
                ORDER BY CASE WHEN s.code = ? THEN 0
                              WHEN s.code LIKE ? ESCAPE '\\' THEN 1
                              WHEN lower(s.name) LIKE ? ESCAPE '\\' THEN 2
                              ELSE 3 END,
                         s.name
                LIMIT ?""",
                (rs, n) -> new StationRow(rs.getLong("id"), rs.getString("code"), rs.getString("name"), rs.getString("state")),
                upper.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%", "%" + escaped + "%",
                upper, upper.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%", escaped + "%", limit);
    }

    public Optional<StationRow> activeStation(String code) {
        return jdbc.query("SELECT id, code, name, state FROM station WHERE code = ? AND active",
                (rs, n) -> new StationRow(rs.getLong("id"), rs.getString("code"), rs.getString("name"), rs.getString("state")),
                code).stream().findFirst();
    }

    /**
     * Trains that call at {@code fromId} and later at {@code toId}, leaving {@code fromId} on {@code journeyDate}.
     * The train's own start date is the journey date minus the boarding stop's departure day, and that date
     * must fall inside the timetable's validity and on one of its running days.
     */
    public List<SearchRow> search(long fromId, long toId, LocalDate journeyDate) {
        return jdbc.query("""
                WITH candidate AS (
                    SELECT t.number, t.name, t.category, v.id AS route_id, v.running_days, v.distances_estimated,
                           v.running_days_assumed, v.source_id, v.effective_from, v.effective_to,
                           a.departure_time, a.departure_day, b.arrival_time, b.arrival_day,
                           a.distance_km AS from_km, b.distance_km AS to_km,
                           CAST(? AS date) - a.departure_day::int AS origin_date
                    FROM route_stop a
                    JOIN route_version v ON v.id = a.route_version_id AND v.status = 'PUBLISHED'
                    JOIN route_stop b ON b.route_version_id = v.id AND b.seq > a.seq AND b.station_id = ?
                    JOIN train t ON t.id = v.train_id AND t.active
                    WHERE a.station_id = ?
                      AND a.boarding_allowed AND b.deboarding_allowed
                      AND a.departure_time IS NOT NULL AND b.arrival_time IS NOT NULL
                )
                SELECT * FROM candidate
                WHERE origin_date >= effective_from
                  AND (effective_to IS NULL OR origin_date <= effective_to)
                  AND (running_days & (1 << (EXTRACT(ISODOW FROM origin_date)::int - 1))) <> 0""",
                (rs, n) -> new SearchRow(rs.getString("number"), rs.getString("name"), rs.getString("category"),
                        rs.getLong("route_id"), rs.getShort("running_days"), rs.getBoolean("distances_estimated"),
                        rs.getBoolean("running_days_assumed"), (Long) rs.getObject("source_id"),
                        rs.getObject("departure_time", LocalTime.class), rs.getInt("departure_day"),
                        rs.getObject("arrival_time", LocalTime.class), rs.getInt("arrival_day"),
                        rs.getInt("from_km"), rs.getInt("to_km"), rs.getObject("origin_date", LocalDate.class)),
                journeyDate, toId, fromId);
    }

    /** The published timetable of a train in force on {@code date}, if any. */
    public Optional<Long> publishedRouteOn(String trainNumber, LocalDate date) {
        return jdbc.queryForList("""
                SELECT v.id FROM route_version v JOIN train t ON t.id = v.train_id
                WHERE t.number = ? AND t.active AND v.status = 'PUBLISHED'
                  AND v.effective_from <= ? AND (v.effective_to IS NULL OR v.effective_to >= ?)""",
                Long.class, trainNumber, date, date).stream().findFirst();
    }

    public List<SourceRow> sources(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        String marks = String.join(",", ids.stream().map(id -> "?").toList());
        return jdbc.query("SELECT id, name, url, license, notes FROM data_source WHERE id IN (" + marks + ") ORDER BY name",
                (rs, n) -> new SourceRow(rs.getLong("id"), rs.getString("name"), rs.getString("url"),
                        rs.getString("license"), rs.getString("notes")),
                ids.toArray());
    }
}
