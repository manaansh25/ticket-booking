package com.berthline.inventory.infrastructure;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

/**
 * Read-only inventory SQL. "Occupied" always means: an allocation on the same run and seat whose
 * segment range overlaps the requested one and which is confirmed, or held and not yet expired by
 * the database's clock. Expired holds therefore free their seats immediately, even before the
 * clean-up job has marked them.
 */
@Component
public class InventoryQueries {

    /** A journey on one run: positions on its route, and the stations and local times at both ends. */
    public record Journey(long runId, String trainNumber, String trainName, LocalDate originDate, String runStatus,
            int fromSeq, int toSeq, String fromCode, String fromName, String toCode, String toName,
            LocalTime departureTime, int departureDay, LocalTime arrivalTime, int arrivalDay) {
    }

    public record ClassCount(String travelClass, int available, int racAvailable, int capacity, int waiting) {
    }

    public record CoachCount(int position, String coachCode, String travelClass, int available, int inQuota) {
    }

    public record CoachInfo(String coachCode, String travelClass, int gridRows, int gridCols) {
    }

    public record SeatRow(long seatId, int seatNo, String berthType, Integer bayNo, String cabinCode, int gridRow,
            int gridCol, String quota, boolean racBerth, boolean booked, boolean held, int takenRacPlaces) {
    }

    /** Overlap test for seat cs on run r against segment [?, ?); bind from, to. */
    private static final String OVERLAPS = """
            sa.run_id = r.id AND sa.composition_seat_id = cs.id
            AND int4range(sa.from_seq, sa.to_seq) && int4range(?, ?)""";
    private static final String ACTIVE = """
            (sa.status = 'CONFIRMED' OR (sa.status = 'HELD' AND sa.expires_at > clock_timestamp()))""";

    private final JdbcTemplate jdbc;

    InventoryQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The run of {@code trainNumber} that leaves {@code fromCode} on {@code journeyDate} and later reaches {@code toCode}. */
    public Optional<Journey> journey(String trainNumber, String fromCode, String toCode, LocalDate journeyDate) {
        return jdbc.query(JOURNEY_SELECT + """
                WHERE t.number = ? AND r.origin_date = CAST(? AS date) - a.departure_day::int""",
                JOURNEY, fromCode, toCode, trainNumber, journeyDate).stream().findFirst();
    }

    /** The same, for a known run. */
    public Optional<Journey> journey(long runId, String fromCode, String toCode) {
        return jdbc.query(JOURNEY_SELECT + " WHERE r.id = ?", JOURNEY, fromCode, toCode, runId).stream().findFirst();
    }

    public boolean runExists(long runId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM train_run WHERE id = ?)", Boolean.class, runId));
    }

    /**
     * Per class: confirmed seats free for the whole segment (RAC berths excluded), free RAC places
     * (two per RAC berth), and how many confirmable seats the class has in this quota.
     */
    public List<ClassCount> classCounts(long runId, int fromSeq, int toSeq, String quota) {
        return jdbc.query("""
                SELECT cc.travel_class,
                       count(*) FILTER (WHERE NOT cs.rac_berth AND NOT EXISTS (
                           SELECT 1 FROM seat_allocation sa WHERE %1$s AND %2$s)) AS available,
                       coalesce(sum(CASE WHEN cs.rac_berth THEN 2 - (
                           SELECT count(DISTINCT sa.slot) FROM seat_allocation sa WHERE %1$s AND %2$s) END), 0) AS rac_available,
                       count(*) FILTER (WHERE NOT cs.rac_berth) AS capacity,
                       (SELECT count(*) FROM waitlist_entry w WHERE w.run_id = ? AND w.travel_class = cc.travel_class
                          AND w.quota = ? AND w.status = 'WAITING') AS waiting
                FROM train_run r
                JOIN composition_coach cc ON cc.composition_id = r.composition_id
                JOIN composition_seat cs ON cs.composition_coach_id = cc.id AND cs.quota = ?
                JOIN travel_class tc ON tc.code = cc.travel_class
                WHERE r.id = ?
                GROUP BY cc.travel_class, tc.sort_order
                ORDER BY tc.sort_order""".formatted(OVERLAPS, ACTIVE),
                (rs, n) -> new ClassCount(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5)),
                fromSeq, toSeq, fromSeq, toSeq, runId, quota, quota, runId);
    }

    /** The coach strip: every coach in running order with its free confirmable seats in this quota. */
    public List<CoachCount> coachCounts(long runId, int fromSeq, int toSeq, String quota, String travelClass) {
        return jdbc.query("""
                SELECT cc.position, cc.coach_code, cc.travel_class,
                       count(*) FILTER (WHERE cs.quota = ? AND NOT cs.rac_berth AND NOT EXISTS (
                           SELECT 1 FROM seat_allocation sa WHERE %1$s AND %2$s)) AS available,
                       count(*) FILTER (WHERE cs.quota = ? AND NOT cs.rac_berth) AS in_quota
                FROM train_run r
                JOIN composition_coach cc ON cc.composition_id = r.composition_id
                JOIN composition_seat cs ON cs.composition_coach_id = cc.id
                WHERE r.id = ? AND (CAST(? AS varchar) IS NULL OR cc.travel_class = ?)
                GROUP BY cc.position, cc.coach_code, cc.travel_class
                ORDER BY cc.position""".formatted(OVERLAPS, ACTIVE),
                (rs, n) -> new CoachCount(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5)),
                quota, fromSeq, toSeq, quota, runId, travelClass, travelClass);
    }

    public Optional<CoachInfo> coach(long runId, String coachCode) {
        return jdbc.query("""
                SELECT cc.coach_code, cc.travel_class, cl.grid_rows, cl.grid_cols
                FROM train_run r
                JOIN composition_coach cc ON cc.composition_id = r.composition_id AND cc.coach_code = ?
                JOIN coach_layout cl ON cl.id = cc.layout_id
                WHERE r.id = ?""",
                (rs, n) -> new CoachInfo(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getInt(4)),
                coachCode, runId).stream().findFirst();
    }

    /** Every seat of one coach with what occupies it during the segment. */
    public List<SeatRow> seats(long runId, String coachCode, int fromSeq, int toSeq) {
        return jdbc.query("""
                SELECT cs.id, ls.seat_no, ls.berth_type, ls.bay_no, ls.cabin_code, ls.grid_row, ls.grid_col,
                       cs.quota, cs.rac_berth,
                       EXISTS (SELECT 1 FROM seat_allocation sa WHERE %1$s AND sa.status = 'CONFIRMED') AS booked,
                       EXISTS (SELECT 1 FROM seat_allocation sa WHERE %1$s
                               AND sa.status = 'HELD' AND sa.expires_at > clock_timestamp()) AS held,
                       (SELECT count(DISTINCT sa.slot) FROM seat_allocation sa WHERE %1$s AND %2$s) AS taken
                FROM train_run r
                JOIN composition_coach cc ON cc.composition_id = r.composition_id AND cc.coach_code = ?
                JOIN composition_seat cs ON cs.composition_coach_id = cc.id
                JOIN layout_seat ls ON ls.id = cs.layout_seat_id
                WHERE r.id = ?
                ORDER BY ls.seat_no""".formatted(OVERLAPS, ACTIVE),
                (rs, n) -> new SeatRow(rs.getLong(1), rs.getInt(2), rs.getString(3), (Integer) rs.getObject(4, Integer.class),
                        rs.getString(5), rs.getInt(6), rs.getInt(7), rs.getString(8), rs.getBoolean(9), rs.getBoolean(10),
                        rs.getBoolean(11), rs.getInt(12)),
                fromSeq, toSeq, fromSeq, toSeq, fromSeq, toSeq, coachCode, runId);
    }

    private static final String JOURNEY_SELECT = """
            SELECT r.id, t.number, t.name, r.origin_date, r.status, a.seq AS from_seq, b.seq AS to_seq,
                   fs.code AS from_code, fs.name AS from_name, ts.code AS to_code, ts.name AS to_name,
                   a.departure_time, a.departure_day, b.arrival_time, b.arrival_day
            FROM train_run r
            JOIN train t ON t.id = r.train_id
            JOIN route_stop a ON a.route_version_id = r.route_version_id
                 AND a.boarding_allowed AND a.departure_time IS NOT NULL
            JOIN station fs ON fs.id = a.station_id AND fs.code = ?
            JOIN route_stop b ON b.route_version_id = r.route_version_id AND b.seq > a.seq
                 AND b.deboarding_allowed AND b.arrival_time IS NOT NULL
            JOIN station ts ON ts.id = b.station_id AND ts.code = ?
            """;

    private static final RowMapper<Journey> JOURNEY = (rs, n) -> new Journey(rs.getLong(1), rs.getString(2),
            rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5), rs.getInt(6), rs.getInt(7),
            rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11),
            rs.getObject(12, LocalTime.class), rs.getInt(13), rs.getObject(14, LocalTime.class), rs.getInt(15));
}
