package com.berthline.inventory.infrastructure;

import com.berthline.inventory.InventoryApi.JourneyRef;
import com.berthline.inventory.InventoryApi.Numbers;
import com.berthline.inventory.InventoryApi.PromotionCandidate;
import com.berthline.inventory.InventoryApi.RacPlace;
import com.berthline.inventory.InventoryApi.WaitClaim;
import com.berthline.inventory.InventoryApi.SeatClaim;
import com.berthline.inventory.InventoryApi.SeatRef;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

/** SQL behind {@link com.berthline.inventory.InventoryApi}. */
@Component
public class AllocationStore {

    private static final String ACTIVE_OVERLAP = """
            sa.run_id = r.id AND sa.composition_seat_id = cs.id
            AND int4range(sa.from_seq, sa.to_seq) && int4range(?, ?)
            AND (sa.status = 'CONFIRMED' OR (sa.status = 'HELD' AND sa.expires_at > clock_timestamp()))""";

    private static final String SEAT_COLUMNS = """
            cs.id, cc.coach_code, cc.position, ls.seat_no, ls.berth_type, ls.bay_no, ls.cabin_code,
            cc.travel_class, cs.quota, cs.rac_berth""";

    private static final RowMapper<SeatRef> SEAT = (rs, n) -> new SeatRef(rs.getLong(1), rs.getString(2), rs.getInt(3),
            rs.getInt(4), rs.getString(5), (Integer) rs.getObject(6, Integer.class), rs.getString(7), rs.getString(8),
            rs.getString(9), rs.getBoolean(10));

    private final JdbcTemplate jdbc;

    AllocationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<JourneyRef> journey(String trainNumber, String fromCode, String toCode, LocalDate journeyDate) {
        return jdbc.query("""
                SELECT r.id, r.composition_id, t.number, t.name, t.category, r.origin_date, r.status, r.booking_opens_at,
                       a.seq, b.seq, fs.id, fs.code, fs.name, ts.id, ts.code, ts.name,
                       a.departure_time, a.departure_day, b.arrival_time, b.arrival_day, b.distance_km - a.distance_km
                FROM train t
                JOIN train_run r ON r.train_id = t.id
                JOIN route_stop a ON a.route_version_id = r.route_version_id
                     AND a.boarding_allowed AND a.departure_time IS NOT NULL
                JOIN station fs ON fs.id = a.station_id AND fs.code = ?
                JOIN route_stop b ON b.route_version_id = r.route_version_id AND b.seq > a.seq
                     AND b.deboarding_allowed AND b.arrival_time IS NOT NULL
                JOIN station ts ON ts.id = b.station_id AND ts.code = ?
                WHERE t.number = ? AND r.origin_date = CAST(? AS date) - a.departure_day::int""",
                this::journeyRow, fromCode, toCode, trainNumber, journeyDate).stream().findFirst();
    }

    public List<SeatRef> seatsByLabel(long runId, List<String> coachCodes, List<Integer> seatNumbers) {
        return jdbc.query("""
                SELECT %s
                FROM train_run r
                JOIN composition_coach cc ON cc.composition_id = r.composition_id
                JOIN composition_seat cs ON cs.composition_coach_id = cc.id
                JOIN layout_seat ls ON ls.id = cs.layout_seat_id
                JOIN unnest(?::varchar[], ?::int[]) AS wanted(coach, seat) ON wanted.coach = cc.coach_code AND wanted.seat = ls.seat_no
                WHERE r.id = ?""".formatted(SEAT_COLUMNS),
                SEAT, coachCodes.toArray(String[]::new), seatNumbers.toArray(Integer[]::new), runId);
    }

    public List<SeatRef> freeSeats(long runId, String travelClass, String quota, int fromSeq, int toSeq) {
        return jdbc.query("""
                SELECT %s
                FROM train_run r
                JOIN composition_coach cc ON cc.composition_id = r.composition_id AND cc.travel_class = ?
                JOIN composition_seat cs ON cs.composition_coach_id = cc.id AND cs.quota = ? AND NOT cs.rac_berth
                JOIN layout_seat ls ON ls.id = cs.layout_seat_id
                WHERE r.id = ? AND NOT EXISTS (SELECT 1 FROM seat_allocation sa WHERE %s)
                ORDER BY cc.position, ls.seat_no""".formatted(SEAT_COLUMNS, ACTIVE_OVERLAP),
                SEAT, travelClass, quota, runId, fromSeq, toSeq);
    }

    public void lockClassQuota(long runId, String travelClass, String quota) {
        jdbc.update("INSERT INTO run_class_quota (run_id, travel_class, quota) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                runId, travelClass, quota);
        jdbc.queryForList("SELECT 1 FROM run_class_quota WHERE run_id = ? AND travel_class = ? AND quota = ? FOR UPDATE",
                runId, travelClass, quota);
    }

    /** Lazy clean-up: an expired hold must never block a new booking while waiting for the sweeper. */
    public int expireStaleHolds(long runId, List<Long> seatIds) {
        return jdbc.update("""
                UPDATE seat_allocation SET status = 'EXPIRED', updated_at = clock_timestamp()
                WHERE run_id = ? AND composition_seat_id = ANY(?::bigint[])
                  AND status = 'HELD' AND expires_at <= clock_timestamp()""",
                runId, seatIds.toArray(Long[]::new));
    }

    /** One statement, rows in seat-id order. The exclusion constraint decides whether it succeeds. */
    public void insertHolds(JourneyRef j, String quota, long bookingId, List<SeatClaim> claims, Instant expiresAt) {
        jdbc.update("""
                INSERT INTO seat_allocation (run_id, composition_id, composition_seat_id, quota, rac_berth, slot,
                    from_seq, to_seq, kind, status, expires_at, booking_id, booking_passenger_id, created_at, updated_at)
                SELECT ?, ?, claim.seat, ?, claim.rac, claim.slot, ?, ?, CASE WHEN claim.rac THEN 'RAC' ELSE 'CNF' END,
                       'HELD', ?, ?, claim.passenger, clock_timestamp(), clock_timestamp()
                FROM unnest(?::bigint[], ?::bigint[], ?::smallint[], ?::boolean[]) WITH ORDINALITY
                     AS claim(seat, passenger, slot, rac, ord)
                ORDER BY claim.ord""",
                j.runId(), j.compositionId(), quota, j.fromSeq(), j.toSeq(), Timestamp.from(expiresAt), bookingId,
                claims.stream().map(SeatClaim::seatId).toArray(Long[]::new),
                claims.stream().map(SeatClaim::bookingPassengerId).toArray(Long[]::new),
                claims.stream().map(c -> (short) c.slot()).toArray(Short[]::new),
                claims.stream().map(SeatClaim::rac).toArray(Boolean[]::new));
    }

    /**
     * Ends everything an unconfirmed booking holds, with the given status; waiting-list entries end as
     * EXPIRED. CONFIRMED rows are included on purpose: an unconfirmed booking can only have them from a
     * confirmation attempt in the same transaction that found another hold already expired, and those
     * must not survive ("all seats or none").
     */
    public int endHolds(long bookingId, String status) {
        jdbc.update("""
                UPDATE waitlist_entry SET status = 'EXPIRED', updated_at = clock_timestamp()
                WHERE booking_id = ? AND status = 'WAITING'""", bookingId);
        return jdbc.update("""
                UPDATE seat_allocation SET status = ?, updated_at = clock_timestamp()
                WHERE booking_id = ? AND status IN ('HELD', 'CONFIRMED')""", status, bookingId);
    }

    /** Live holds only: an expired hold is never revived. */
    public int extendHolds(long bookingId, Instant until) {
        return jdbc.update("""
                UPDATE seat_allocation SET expires_at = ?, updated_at = clock_timestamp()
                WHERE booking_id = ? AND status = 'HELD' AND expires_at > clock_timestamp() AND expires_at < ?""",
                Timestamp.from(until), bookingId, Timestamp.from(until));
    }

    /** The atomic check-and-confirm: only holds still live by the database clock are confirmed. */
    public int confirm(long bookingId) {
        return jdbc.update("""
                UPDATE seat_allocation SET status = 'CONFIRMED', expires_at = NULL, updated_at = clock_timestamp()
                WHERE booking_id = ? AND status = 'HELD' AND expires_at > clock_timestamp()""", bookingId);
    }

    public int capacity(long runId, String travelClass, String quota) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM train_run r
                JOIN composition_coach cc ON cc.composition_id = r.composition_id AND cc.travel_class = ?
                JOIN composition_seat cs ON cs.composition_coach_id = cc.id AND cs.quota = ? AND NOT cs.rac_berth
                WHERE r.id = ?""", Integer.class, travelClass, quota, runId);
    }

    public List<RacPlace> freeRacPlaces(long runId, String travelClass, String quota, int fromSeq, int toSeq) {
        return jdbc.query("""
                SELECT %s, place.slot,
                       (SELECT count(*) FROM seat_allocation sa WHERE %s) AS taken
                FROM train_run r
                JOIN composition_coach cc ON cc.composition_id = r.composition_id AND cc.travel_class = ?
                JOIN composition_seat cs ON cs.composition_coach_id = cc.id AND cs.quota = ? AND cs.rac_berth
                JOIN layout_seat ls ON ls.id = cs.layout_seat_id
                CROSS JOIN (VALUES (1), (2)) AS place(slot)
                WHERE r.id = ? AND NOT EXISTS (SELECT 1 FROM seat_allocation sa WHERE %s AND sa.slot = place.slot)
                ORDER BY taken DESC, cc.position, ls.seat_no, place.slot""".formatted(SEAT_COLUMNS, ACTIVE_OVERLAP, ACTIVE_OVERLAP),
                (rs, n) -> new RacPlace(SEAT.mapRow(rs, n), rs.getInt(11)),
                fromSeq, toSeq, travelClass, quota, runId, fromSeq, toSeq);
    }

    /** Reserves numbers on the (already locked) class/quota row. */
    public Numbers takeNumbers(long runId, String travelClass, String quota, int racCount, int wlCount) {
        return jdbc.queryForObject("""
                UPDATE run_class_quota SET rac_next_no = rac_next_no + ?, wl_next_no = wl_next_no + ?
                WHERE run_id = ? AND travel_class = ? AND quota = ?
                RETURNING rac_next_no - ?, wl_next_no - ?""",
                (rs, n) -> new Numbers(rs.getInt(1), rs.getInt(2)),
                racCount, wlCount, runId, travelClass, quota, racCount, wlCount);
    }

    public int waitingCount(long runId, String travelClass, String quota) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM waitlist_entry
                WHERE run_id = ? AND travel_class = ? AND quota = ? AND status = 'WAITING'""",
                Integer.class, runId, travelClass, quota);
    }

    public void addToWaitlist(JourneyRef j, String travelClass, String quota, long bookingId, List<WaitClaim> claims) {
        jdbc.update("""
                INSERT INTO waitlist_entry (run_id, travel_class, quota, from_seq, to_seq, booking_id,
                    booking_passenger_id, wl_no, status, created_at, updated_at)
                SELECT ?, ?, ?, ?, ?, ?, claim.passenger, claim.wl, 'WAITING', clock_timestamp(), clock_timestamp()
                FROM unnest(?::bigint[], ?::int[]) AS claim(passenger, wl)""",
                j.runId(), travelClass, quota, j.fromSeq(), j.toSeq(), bookingId,
                claims.stream().map(WaitClaim::bookingPassengerId).toArray(Long[]::new),
                claims.stream().map(WaitClaim::wlNo).toArray(Integer[]::new));
    }

    public Map<Long, Integer> waitlistPositions(long bookingId) {
        Map<Long, Integer> positions = new HashMap<>();
        jdbc.query("""
                SELECT mine.booking_passenger_id,
                       (SELECT count(*) FROM waitlist_entry other
                        WHERE other.run_id = mine.run_id AND other.travel_class = mine.travel_class
                          AND other.quota = mine.quota AND other.status = 'WAITING' AND other.wl_no <= mine.wl_no)
                FROM waitlist_entry mine WHERE mine.booking_id = ? AND mine.status = 'WAITING'""",
                rs -> { positions.put(rs.getLong(1), rs.getInt(2)); }, bookingId);
        return positions;
    }

    // ---- cancellation and promotion ------------------------------------------------------------

    public int cancelPassengers(long bookingId, Collection<Long> passengerIds) {
        Long[] ids = passengerIds.toArray(Long[]::new);
        int waiting = jdbc.update("""
                UPDATE waitlist_entry SET status = 'CANCELLED', updated_at = clock_timestamp()
                WHERE booking_id = ? AND booking_passenger_id = ANY(?::bigint[]) AND status = 'WAITING'""", bookingId, ids);
        return waiting + jdbc.update("""
                UPDATE seat_allocation SET status = 'CANCELLED', expires_at = NULL, updated_at = clock_timestamp()
                WHERE booking_id = ? AND booking_passenger_id = ANY(?::bigint[]) AND status IN ('HELD', 'CONFIRMED')""",
                bookingId, ids);
    }

    public List<PromotionCandidate> promotionCandidates(long runId, String travelClass, String quota) {
        return jdbc.query("""
                SELECT booking_id, booking_passenger_id, on_rac, from_seq, to_seq FROM (
                    SELECT sa.booking_id, sa.booking_passenger_id, true AS on_rac, sa.from_seq, sa.to_seq, 0 AS grp, sa.id AS ord
                    FROM seat_allocation sa
                    JOIN composition_seat cs ON cs.id = sa.composition_seat_id
                    JOIN composition_coach cc ON cc.id = cs.composition_coach_id AND cc.travel_class = ?
                    WHERE sa.run_id = ? AND sa.quota = ? AND sa.kind = 'RAC' AND sa.status = 'CONFIRMED'
                      AND sa.booking_passenger_id IS NOT NULL
                    UNION ALL
                    SELECT w.booking_id, w.booking_passenger_id, false, w.from_seq, w.to_seq, 1, w.wl_no
                    FROM waitlist_entry w
                    WHERE w.run_id = ? AND w.travel_class = ? AND w.quota = ? AND w.status = 'WAITING'
                ) c ORDER BY grp, ord""",
                (rs, n) -> new PromotionCandidate(rs.getLong(1), rs.getLong(2), rs.getBoolean(3), rs.getInt(4), rs.getInt(5)),
                travelClass, runId, quota, runId, travelClass, quota);
    }

    /** The passenger's confirmed RAC place, locked: (allocation id, booking id, from_seq, to_seq). */
    public Optional<long[]> lockActiveRac(long passengerId) {
        return jdbc.query("""
                SELECT id, booking_id, from_seq, to_seq FROM seat_allocation
                WHERE booking_passenger_id = ? AND kind = 'RAC' AND status = 'CONFIRMED' FOR UPDATE""",
                (rs, n) -> new long[] {rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)}, passengerId)
                .stream().findFirst();
    }

    /** The passenger's waiting-list entry, locked: (entry id, booking id, from_seq, to_seq). */
    public Optional<long[]> lockWaiting(long passengerId) {
        return jdbc.query("""
                SELECT id, booking_id, from_seq, to_seq FROM waitlist_entry
                WHERE booking_passenger_id = ? AND status = 'WAITING' FOR UPDATE""",
                (rs, n) -> new long[] {rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)}, passengerId)
                .stream().findFirst();
    }

    public void setAllocationStatus(long allocationId, String status) {
        jdbc.update("UPDATE seat_allocation SET status = ?, updated_at = clock_timestamp() WHERE id = ?", status, allocationId);
    }

    public void setWaitlistStatus(long entryId, String status) {
        jdbc.update("UPDATE waitlist_entry SET status = ?, updated_at = clock_timestamp() WHERE id = ?", status, entryId);
    }

    /**
     * Places a confirmed allocation, unless the place is taken for an overlapping segment: then nothing is
     * inserted and false is returned (ON CONFLICT DO NOTHING also covers the exclusion constraint), so the
     * caller's transaction stays usable and can try another seat.
     */
    public boolean insertConfirmed(long runId, long bookingId, long passengerId, int fromSeq, int toSeq, SeatRef seat, int slot) {
        expireStaleHolds(runId, List.of(seat.seatId()));
        return jdbc.update("""
                INSERT INTO seat_allocation (run_id, composition_id, composition_seat_id, quota, rac_berth, slot,
                    from_seq, to_seq, kind, status, booking_id, booking_passenger_id, created_at, updated_at)
                SELECT r.id, r.composition_id, ?, ?, ?, ?, ?, ?, CASE WHEN ? THEN 'RAC' ELSE 'CNF' END, 'CONFIRMED', ?, ?,
                       clock_timestamp(), clock_timestamp()
                FROM train_run r WHERE r.id = ?
                ON CONFLICT DO NOTHING""",
                seat.seatId(), seat.quota(), seat.racBerth(), slot, fromSeq, toSeq, seat.racBerth(), bookingId, passengerId,
                runId) == 1;
    }

    public List<String> occupied(long runId, int fromSeq, int toSeq, Collection<Long> seatIds) {
        return jdbc.queryForList("""
                SELECT cc.coach_code || '-' || ls.seat_no
                FROM train_run r
                JOIN composition_coach cc ON cc.composition_id = r.composition_id
                JOIN composition_seat cs ON cs.composition_coach_id = cc.id
                JOIN layout_seat ls ON ls.id = cs.layout_seat_id
                WHERE r.id = ? AND cs.id = ANY(?::bigint[]) AND EXISTS (SELECT 1 FROM seat_allocation sa WHERE %s)
                ORDER BY cc.position, ls.seat_no""".formatted(ACTIVE_OVERLAP),
                String.class, runId, seatIds.toArray(Long[]::new), fromSeq, toSeq);
    }

    public Instant databaseNow() {
        return jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class).toInstant();
    }

    private JourneyRef journeyRow(ResultSet rs, int n) throws SQLException {
        LocalDate origin = rs.getObject(6, LocalDate.class);
        return new JourneyRef(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), origin,
                rs.getString(7), rs.getObject(8, OffsetDateTime.class).withOffsetSameInstant(ZoneOffset.UTC).toInstant(),
                rs.getInt(9), rs.getInt(10), rs.getLong(11), rs.getString(12), rs.getString(13), rs.getLong(14),
                rs.getString(15), rs.getString(16),
                origin.plusDays(rs.getInt(18)).atTime(rs.getObject(17, LocalTime.class)),
                origin.plusDays(rs.getInt(20)).atTime(rs.getObject(19, LocalTime.class)), rs.getInt(21));
    }
}
