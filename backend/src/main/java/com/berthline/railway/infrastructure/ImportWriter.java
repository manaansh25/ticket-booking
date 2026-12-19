package com.berthline.railway.infrastructure;

import com.berthline.railway.application.DatameetImportPlanner.ImportPlan;
import com.berthline.railway.application.DatameetImportPlanner.RoutePlan;
import com.berthline.railway.application.DatameetImportPlanner.StationRow;
import com.berthline.railway.application.DatameetImportPlanner.TrainRow;
import com.berthline.railway.domain.RunningDays;
import com.berthline.railway.domain.StopDraft;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes an import plan with batched SQL (hundreds of thousands of rows would be slow through JPA).
 * Runs inside the caller's transaction, so an import is applied completely or not at all.
 *
 * <p>Ownership: rows created by an administrator (or another source) are never overwritten, and a
 * train that already has timetables is left alone, so an import can be repeated safely.
 */
@Component
public class ImportWriter {

    private static final int BATCH = 5_000;

    private final JdbcTemplate jdbc;

    ImportWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public long upsertSource(String name, String url, String license, String notes, OffsetDateTime now) {
        return jdbc.queryForObject("""
                INSERT INTO data_source (name, url, license, notes, retrieved_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (name) DO UPDATE SET url = EXCLUDED.url, license = EXCLUDED.license,
                    notes = EXCLUDED.notes, updated_at = EXCLUDED.updated_at
                RETURNING id""", Long.class, name, url, license, notes, now, now, now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, Integer> apply(ImportPlan plan, long sourceId, LocalDate effectiveFrom, OffsetDateTime now) {
        Map<String, Integer> result = new LinkedHashMap<>();
        writeStations(plan.stations(), sourceId, now, result);
        writeTrains(plan.trains(), sourceId, now, result);
        writeRoutes(plan.routes(), sourceId, effectiveFrom, now, result);
        return result;
    }

    private void writeStations(List<StationRow> rows, long sourceId, OffsetDateTime now, Map<String, Integer> result) {
        Set<String> ours = new HashSet<>(jdbc.queryForList(
                "SELECT code FROM station WHERE source_id = ?", String.class, sourceId));
        Set<String> others = new HashSet<>(jdbc.queryForList(
                "SELECT code FROM station WHERE source_id IS DISTINCT FROM ?", String.class, sourceId));
        List<Object[]> batch = new ArrayList<>();
        int inserted = 0;
        int updated = 0;
        for (StationRow s : rows) {
            if (others.contains(s.code())) {
                continue; // an administrator's (or another source's) station wins
            }
            if (ours.contains(s.code())) {
                updated++;
            } else {
                inserted++;
            }
            batch.add(new Object[] {s.code(), s.name(), s.state(), s.latitude(), s.longitude(), sourceId, now, now});
        }
        batchUpdate("""
                INSERT INTO station (code, name, state, latitude, longitude, source_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (code) DO UPDATE SET name = EXCLUDED.name, state = EXCLUDED.state,
                    latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude,
                    updated_at = EXCLUDED.updated_at, version = station.version + 1
                WHERE station.source_id = EXCLUDED.source_id""", batch);
        result.put("stationsInserted", inserted);
        result.put("stationsUpdated", updated);
        result.put("stationsKeptAsEdited", (int) rows.stream().filter(s -> others.contains(s.code())).count());
    }

    private void writeTrains(List<TrainRow> rows, long sourceId, OffsetDateTime now, Map<String, Integer> result) {
        Set<String> ours = new HashSet<>(jdbc.queryForList(
                "SELECT number FROM train WHERE source_id = ?", String.class, sourceId));
        Set<String> others = new HashSet<>(jdbc.queryForList(
                "SELECT number FROM train WHERE source_id IS DISTINCT FROM ?", String.class, sourceId));
        List<Object[]> batch = new ArrayList<>();
        int inserted = 0;
        int updated = 0;
        for (TrainRow t : rows) {
            if (others.contains(t.number())) {
                continue;
            }
            if (ours.contains(t.number())) {
                updated++;
            } else {
                inserted++;
            }
            batch.add(new Object[] {t.number(), t.name(), t.category().name(), sourceId, now, now});
        }
        batchUpdate("""
                INSERT INTO train (number, name, category, source_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (number) DO UPDATE SET name = EXCLUDED.name, category = EXCLUDED.category,
                    updated_at = EXCLUDED.updated_at, version = train.version + 1
                WHERE train.source_id = EXCLUDED.source_id""", batch);
        result.put("trainsInserted", inserted);
        result.put("trainsUpdated", updated);
        result.put("trainsKeptAsEdited", (int) rows.stream().filter(t -> others.contains(t.number())).count());
    }

    private void writeRoutes(List<RoutePlan> routes, long sourceId, LocalDate effectiveFrom, OffsetDateTime now,
            Map<String, Integer> result) {
        Map<String, Long> trainIds = new HashMap<>();
        jdbc.query("SELECT number, id FROM train WHERE source_id = ?",
                rs -> { trainIds.put(rs.getString(1), rs.getLong(2)); }, sourceId);
        Set<Long> withTimetables = new HashSet<>(jdbc.queryForList(
                "SELECT DISTINCT train_id FROM route_version", Long.class));
        Map<String, Long> stationIds = new HashMap<>();
        jdbc.query("SELECT code, id FROM station", rs -> { stationIds.put(rs.getString(1), rs.getLong(2)); });

        List<Object[]> stops = new ArrayList<>();
        int created = 0;
        int skipped = 0;
        for (RoutePlan route : routes) {
            Long trainId = trainIds.get(route.trainNumber());
            if (trainId == null || withTimetables.contains(trainId)) {
                skipped++; // train owned by someone else, or its timetables are already managed
                continue;
            }
            long routeId = jdbc.queryForObject("""
                    INSERT INTO route_version (train_id, version_no, status, running_days, effective_from,
                        source_id, distances_estimated, running_days_assumed, created_at, updated_at)
                    VALUES (?, 1, 'PUBLISHED', ?, ?, ?, true, true, ?, ?) RETURNING id""",
                    Long.class, trainId, RunningDays.EVERY_DAY, effectiveFrom, sourceId, now, now);
            created++;
            short seq = 0;
            for (StopDraft s : route.stops()) {
                stops.add(new Object[] {routeId, seq++, stationIds.get(s.stationCode()), s.arrivalTime(),
                        s.arrivalDay(), s.departureTime(), s.departureDay(), s.distanceKm()});
            }
            if (stops.size() >= BATCH) {
                insertStops(stops);
                stops.clear();
            }
        }
        insertStops(stops);
        result.put("timetablesCreated", created);
        result.put("timetablesSkippedAlreadyManaged", skipped);
    }

    private void insertStops(List<Object[]> stops) {
        batchUpdate("""
                INSERT INTO route_stop (route_version_id, seq, station_id, arrival_time, arrival_day,
                    departure_time, departure_day, distance_km)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", stops);
    }

    private void batchUpdate(String sql, List<Object[]> rows) {
        for (int from = 0; from < rows.size(); from += BATCH) {
            jdbc.batchUpdate(sql, rows.subList(from, Math.min(rows.size(), from + BATCH)));
        }
    }
}
