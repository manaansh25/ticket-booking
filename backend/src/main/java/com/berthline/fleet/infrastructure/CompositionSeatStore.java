package com.berthline.fleet.infrastructure;

import com.berthline.fleet.domain.BerthType;
import com.berthline.fleet.domain.Quota;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Composition seats are many (about 1,400 for a 20-coach train) and are always handled in bulk,
 * so they are written with set-based SQL rather than one entity at a time. Callers flush their
 * JPA changes first, because these statements read composition_coach rows.
 */
@Component
public class CompositionSeatStore {

    public record CoachSeatCount(String coachCode, Quota quota, int seats, int racBerths) {
    }

    public record Seat(long id, int seatNo, BerthType berthType, Integer bayNo, String cabinCode, int gridRow,
            int gridCol, boolean racCapable, Quota quota, boolean racBerth) {
    }

    private final JdbcTemplate jdbc;

    CompositionSeatStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** One seat per layout seat for every coach, General quota and no RAC to start with. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int createSeats(long compositionId) {
        return jdbc.update("""
                INSERT INTO composition_seat (composition_coach_id, composition_id, layout_id, layout_seat_id)
                SELECT cc.id, cc.composition_id, cc.layout_id, ls.id
                FROM composition_coach cc JOIN layout_seat ls ON ls.layout_id = cc.layout_id
                WHERE cc.composition_id = ?""", compositionId);
    }

    /** Copies quota and RAC settings to coaches with the same code and layout in another composition. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int copySettings(long fromCompositionId, long toCompositionId) {
        return jdbc.update("""
                UPDATE composition_seat target SET quota = source.quota, rac_berth = source.rac_berth
                FROM composition_seat source
                JOIN composition_coach source_coach ON source_coach.id = source.composition_coach_id,
                     composition_coach target_coach
                WHERE source_coach.composition_id = ? AND target_coach.composition_id = ?
                  AND target.composition_coach_id = target_coach.id
                  AND target_coach.coach_code = source_coach.coach_code
                  AND target_coach.layout_id = source_coach.layout_id
                  AND target.layout_seat_id = source.layout_seat_id""", fromCompositionId, toCompositionId);
    }

    /** How many seats in the range are not side lower berths (which alone may be RAC berths). */
    public int countNotRacCapable(long compositionId, String coachCode, int fromSeat, int toSeat) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM composition_seat cs
                JOIN composition_coach cc ON cc.id = cs.composition_coach_id
                JOIN layout_seat ls ON ls.id = cs.layout_seat_id
                WHERE cc.composition_id = ? AND cc.coach_code = ? AND ls.seat_no BETWEEN ? AND ?
                  AND NOT ls.rac_capable""", Integer.class, compositionId, coachCode, fromSeat, toSeat);
    }

    /** Sets quota and RAC for a seat-number range of one coach; returns how many seats changed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int assign(long compositionId, String coachCode, int fromSeat, int toSeat, Quota quota, boolean racBerth) {
        return jdbc.update("""
                UPDATE composition_seat cs SET quota = ?, rac_berth = ?
                FROM composition_coach cc, layout_seat ls
                WHERE cc.id = cs.composition_coach_id AND ls.id = cs.layout_seat_id
                  AND cc.composition_id = ? AND cc.coach_code = ? AND ls.seat_no BETWEEN ? AND ?""",
                quota.name(), racBerth, compositionId, coachCode, fromSeat, toSeat);
    }

    /** Makes every side lower berth of a coach an RAC berth (general quota). */
    @Transactional(propagation = Propagation.MANDATORY)
    public int markRacBerths(long compositionId, String coachCode) {
        return jdbc.update("""
                UPDATE composition_seat cs SET rac_berth = true, quota = 'GENERAL'
                FROM composition_coach cc, layout_seat ls
                WHERE cc.id = cs.composition_coach_id AND ls.id = cs.layout_seat_id
                  AND cc.composition_id = ? AND cc.coach_code = ? AND ls.rac_capable""", compositionId, coachCode);
    }

    public List<CoachSeatCount> counts(long compositionId) {
        return jdbc.query("""
                SELECT cc.coach_code, cs.quota, count(*) AS seats, count(*) FILTER (WHERE cs.rac_berth) AS rac
                FROM composition_seat cs JOIN composition_coach cc ON cc.id = cs.composition_coach_id
                WHERE cc.composition_id = ?
                GROUP BY cc.coach_code, cs.quota""",
                (rs, n) -> new CoachSeatCount(rs.getString("coach_code"), Quota.valueOf(rs.getString("quota")),
                        rs.getInt("seats"), rs.getInt("rac")),
                compositionId);
    }

    public List<Seat> seats(long compositionId, String coachCode) {
        return jdbc.query("""
                SELECT cs.id, ls.seat_no, ls.berth_type, ls.bay_no, ls.cabin_code, ls.grid_row, ls.grid_col,
                       ls.rac_capable, cs.quota, cs.rac_berth
                FROM composition_seat cs
                JOIN composition_coach cc ON cc.id = cs.composition_coach_id
                JOIN layout_seat ls ON ls.id = cs.layout_seat_id
                WHERE cc.composition_id = ? AND cc.coach_code = ?
                ORDER BY ls.seat_no""",
                (rs, n) -> new Seat(rs.getLong("id"), rs.getInt("seat_no"), BerthType.valueOf(rs.getString("berth_type")),
                        (Integer) rs.getObject("bay_no", Integer.class), rs.getString("cabin_code"), rs.getInt("grid_row"),
                        rs.getInt("grid_col"), rs.getBoolean("rac_capable"), Quota.valueOf(rs.getString("quota")),
                        rs.getBoolean("rac_berth")),
                compositionId, coachCode);
    }
}
