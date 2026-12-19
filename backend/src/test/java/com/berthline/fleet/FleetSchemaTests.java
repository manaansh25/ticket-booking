package com.berthline.fleet;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.berthline.TestcontainersConfiguration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database's own guarantees for coaches and seats. Rolled back after each test; the statement
 * expected to fail is always last, because PostgreSQL aborts the transaction on an error.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class FleetSchemaTests {

    private static final AtomicInteger NEXT_TRAIN = new AtomicInteger(50000);

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void aCoachMustHaveItsLayoutsClass() {
        long sleeperLayout = layout("SL");
        long composition = composition();

        assertRejected(() -> jdbc.update("""
                INSERT INTO composition_coach (composition_id, position, coach_code, travel_class, layout_id)
                VALUES (?, 0, 'B1', '3A', ?)""", composition, sleeperLayout));
    }

    @Test
    void aSeatMustComeFromItsCoachsLayout() {
        long layoutA = layout("3A");
        long layoutB = layout("3A");
        long seatOfB = seat(layoutB, 1, "LB", false);
        long coach = coach(composition(), "B1", "3A", layoutA);

        // Claiming layout B for the seat breaks the coach link; claiming layout A breaks the seat link.
        assertRejected(() -> jdbc.update("""
                INSERT INTO composition_seat (composition_coach_id, composition_id, layout_id, layout_seat_id)
                SELECT ?, composition_id, ?, ? FROM composition_coach WHERE id = ?""",
                coach, layoutA, seatOfB, coach));
    }

    @Test
    void aRacBerthMustBeInTheGeneralQuota() {
        long layout = layout("SL");
        long seat = seat(layout, 7, "SL", true);
        long coach = coach(composition(), "S1", "SL", layout);

        assertRejected(() -> jdbc.update("""
                INSERT INTO composition_seat (composition_coach_id, composition_id, layout_id, layout_seat_id, quota, rac_berth)
                SELECT ?, composition_id, ?, ?, 'TATKAL', true FROM composition_coach WHERE id = ?""",
                coach, layout, seat, coach));
    }

    @Test
    void onlySideLowerBerthsMayBeRacCapable() {
        long layout = layout("SL");

        assertRejected(() -> seat(layout, 1, "LB", true));
    }

    @Test
    void aSeatPositionIsUniqueWithinALayout() {
        long layout = layout("SL");
        seat(layout, 1, "LB", false);

        assertRejected(() -> jdbc.update("""
                INSERT INTO layout_seat (layout_id, seat_no, berth_type, grid_row, grid_col) VALUES (?, 2, 'MB', 1, 1)""", // seat 1 sits at row 1, column 1
                layout));
    }

    @Test
    void publishedCompositionsOfOneTrainMayNotOverlap() {
        long train = train();
        insertComposition(train, 1, "PUBLISHED", "2026-01-01", "2026-06-30");
        assertThatCode(() -> insertComposition(train, 2, "DRAFT", "2026-03-01", null)).doesNotThrowAnyException();

        assertRejected(() -> insertComposition(train, 3, "PUBLISHED", "2026-06-01", null));
    }

    @Test
    void aLayoutUsedByASeatCannotBeDeleted() {
        long layout = layout("SL");
        long seat = seat(layout, 1, "LB", false);
        long coach = coach(composition(), "S1", "SL", layout);
        jdbc.update("""
                INSERT INTO composition_seat (composition_coach_id, composition_id, layout_id, layout_seat_id)
                SELECT ?, composition_id, ?, ? FROM composition_coach WHERE id = ?""", coach, layout, seat, coach);

        assertRejected(() -> jdbc.update("DELETE FROM coach_layout WHERE id = ?", layout));
    }

    @Test
    void coachCodesHaveALetterPrefixAndANumber() {
        long layout = layout("SL");

        assertRejected(() -> coach(composition(), "SLEEPER", "SL", layout));
    }

    // ---- helpers --------------------------------------------------------------------------

    private static void assertRejected(Runnable statement) {
        assertThatThrownBy(statement::run).isInstanceOf(DataIntegrityViolationException.class);
    }

    private long layout(String travelClass) {
        return jdbc.queryForObject("""
                INSERT INTO coach_layout (code, travel_class, name, grid_rows, grid_cols, status, created_at, updated_at)
                VALUES (?, ?, 'Test layout', 5, 18, 'ACTIVE', now(), now()) RETURNING id""",
                Long.class, "T-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(), travelClass);
    }

    private long seat(long layout, int seatNo, String berth, boolean racCapable) {
        return jdbc.queryForObject("""
                INSERT INTO layout_seat (layout_id, seat_no, berth_type, grid_row, grid_col, rac_capable)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id""", Long.class, layout, seatNo, berth, seatNo % 5, seatNo, racCapable);
    }

    private long train() {
        return jdbc.queryForObject("""
                INSERT INTO train (number, name, category, created_at, updated_at)
                VALUES (?, 'Test', 'EXPRESS', now(), now()) RETURNING id""", Long.class, String.valueOf(NEXT_TRAIN.getAndIncrement()));
    }

    private long composition() {
        return insertComposition(train(), 1, "DRAFT", "2026-01-01", null);
    }

    private long insertComposition(long train, int versionNo, String status, String from, String to) {
        return jdbc.queryForObject("""
                INSERT INTO composition (train_id, version_no, status, effective_from, effective_to, created_at, updated_at)
                VALUES (?, ?, ?, ?::date, ?::date, now(), now()) RETURNING id""", Long.class, train, versionNo, status, from, to);
    }

    private long coach(long composition, String code, String travelClass, long layout) {
        return jdbc.queryForObject("""
                INSERT INTO composition_coach (composition_id, position, coach_code, travel_class, layout_id)
                VALUES (?, 0, ?, ?, ?) RETURNING id""", Long.class, composition, code, travelClass, layout);
    }
}
