package com.berthline.inventory;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import com.berthline.fleet.domain.LayoutTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Builds a small, complete network straight in SQL for inventory tests:
 * a train calling at 5 stations (segments 0..3), a sleeper layout of 4 seats
 * (1 LB, 2 UB, 3 SL which may be RAC, 4 LB), and a published composition of two coaches:
 * S1 (seat 3 is an RAC berth) and S2 (seats 1-2 in Tatkal quota). One run on {@code originDate}.
 */
public final class InventoryFixture {

    private static final AtomicInteger NEXT_TRAIN = new AtomicInteger(70000);

    public final String trainNumber;
    public final long trainId;
    public final long routeId;
    public final long compositionId;
    public final long runId;
    public final LocalDate originDate;
    public final List<String> stations = new ArrayList<>();
    private final Map<String, Long> seats = new HashMap<>();

    public InventoryFixture(JdbcTemplate jdbc, LocalDate originDate) {
        this(jdbc, originDate, false, 0);
    }

    /**
     * A one-coach train with a full 72-berth sleeper coach S1 (the SL_72 template, all general quota,
     * the nine side lowers as RAC berths): 63 confirmable berths and 18 RAC places.
     */
    public static InventoryFixture largeSleeper(JdbcTemplate jdbc, LocalDate originDate) {
        return new InventoryFixture(jdbc, originDate, true, 0);
    }

    /** The 72-berth coach with berths 1..{@code lastTatkalSeat} in the Tatkal quota (no RAC among them). */
    public static InventoryFixture largeSleeperWithTatkal(JdbcTemplate jdbc, LocalDate originDate, int lastTatkalSeat) {
        return new InventoryFixture(jdbc, originDate, true, lastTatkalSeat);
    }

    private InventoryFixture(JdbcTemplate jdbc, LocalDate originDate, boolean large, int lastTatkalSeat) {
        this.originDate = originDate;
        String prefix = "Fx" + UUID.randomUUID().toString().substring(0, 5);
        for (String name : List.of("Alpha", "Bravo", "Charlie", "Delta", "Echo")) {
            String code = UUID.randomUUID().toString().replace("-", "").substring(0, 7).toUpperCase();
            jdbc.update("INSERT INTO station (code, name, created_at, updated_at) VALUES (?, ?, now(), now())",
                    code, prefix + " " + name);
            stations.add(code);
        }
        trainNumber = String.valueOf(NEXT_TRAIN.getAndIncrement());
        trainId = jdbc.queryForObject("""
                INSERT INTO train (number, name, category, created_at, updated_at)
                VALUES (?, 'Fixture Express', 'EXPRESS', now(), now()) RETURNING id""", Long.class, trainNumber);
        routeId = jdbc.queryForObject("""
                INSERT INTO route_version (train_id, version_no, status, running_days, effective_from, created_at, updated_at)
                VALUES (?, 1, 'PUBLISHED', 127, DATE '2020-01-01', now(), now()) RETURNING id""", Long.class, trainId);
        String[][] stops = {{null, "08:00"}, {"09:00", "09:05"}, {"10:00", "10:05"}, {"11:00", "11:05"}, {"12:00", null}};
        for (int i = 0; i < 5; i++) {
            jdbc.update("""
                    INSERT INTO route_stop (route_version_id, seq, station_id, arrival_time, arrival_day,
                                            departure_time, departure_day, distance_km)
                    VALUES (?, ?, (SELECT id FROM station WHERE code = ?), ?::time, ?, ?::time, ?, ?)""",
                    routeId, i, stations.get(i), stops[i][0], stops[i][0] == null ? null : 0,
                    stops[i][1], stops[i][1] == null ? null : 0, i * 100);
        }

        long layout = jdbc.queryForObject("""
                INSERT INTO coach_layout (code, travel_class, name, grid_rows, grid_cols, status, created_at, updated_at)
                VALUES (?, 'SL', 'Fixture sleeper', 5, 4, 'ACTIVE', now(), now()) RETURNING id""",
                Long.class, "FX-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        Object[][] layoutSeats = large
                ? LayoutTemplate.SL_72.seats().stream().map(d -> new Object[] {d.seatNo(), d.berthType().name(), d.gridRow(),
                        d.gridCol(), d.racCapable()}).toArray(Object[][]::new)
                : new Object[][] {{1, "LB", 2, 0, false}, {2, "UB", 0, 0, false}, {3, "SL", 4, 0, true}, {4, "LB", 2, 1, false}};
        jdbc.update("UPDATE coach_layout SET grid_cols = 18 WHERE id = ?", layout);
        for (Object[] s : layoutSeats) {
            jdbc.update("""
                    INSERT INTO layout_seat (layout_id, seat_no, berth_type, bay_no, grid_row, grid_col, rac_capable)
                    VALUES (?, ?, ?, 1, ?, ?, ?)""", layout, s[0], s[1], s[2], s[3], s[4]);
        }
        compositionId = jdbc.queryForObject("""
                INSERT INTO composition (train_id, version_no, status, effective_from, created_at, updated_at)
                VALUES (?, 1, 'PUBLISHED', DATE '2020-01-01', now(), now()) RETURNING id""", Long.class, trainId);
        for (int position = 0; position < (large ? 1 : 2); position++) {
            String coach = "S" + (position + 1);
            long coachId = jdbc.queryForObject("""
                    INSERT INTO composition_coach (composition_id, position, coach_code, travel_class, layout_id)
                    VALUES (?, ?, ?, 'SL', ?) RETURNING id""", Long.class, compositionId, position, coach, layout);
            jdbc.update("""
                    INSERT INTO composition_seat (composition_coach_id, composition_id, layout_id, layout_seat_id, quota, rac_berth)
                    SELECT ?, ?, ?, ls.id,
                           CASE WHEN ? AND ls.seat_no <= ? THEN 'TATKAL'
                                WHEN ? = 'S2' AND ls.seat_no <= 2 THEN 'TATKAL' ELSE 'GENERAL' END,
                           CASE WHEN ? THEN ls.rac_capable AND ls.seat_no > ? ELSE (? = 'S1' AND ls.seat_no = 3) END
                    FROM layout_seat ls WHERE ls.layout_id = ?""", coachId, compositionId, layout, large, lastTatkalSeat, coach,
                    large, lastTatkalSeat, coach, layout);
            jdbc.query("""
                    SELECT ls.seat_no, cs.id FROM composition_seat cs JOIN layout_seat ls ON ls.id = cs.layout_seat_id
                    WHERE cs.composition_coach_id = ?""", rs -> {
                seats.put(coach + "-" + rs.getInt(1), rs.getLong(2));
            }, coachId);
        }
        runId = jdbc.queryForObject("""
                INSERT INTO train_run (train_id, origin_date, route_version_id, composition_id, status, booking_opens_at, created_at)
                VALUES (?, ?, ?, ?, 'SCHEDULED', now(), now()) RETURNING id""",
                Long.class, trainId, originDate, routeId, compositionId);
    }

    /** The composition_seat id of e.g. "S1-3". */
    public long seat(String coachAndNumber) {
        return seats.get(coachAndNumber);
    }
}
