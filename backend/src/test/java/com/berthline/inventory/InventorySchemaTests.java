package com.berthline.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.berthline.TestcontainersConfiguration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The segment-inventory guarantees, proved at the database level before any booking code exists.
 * Not transactional: every insert commits, exactly as concurrent bookings will.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class InventorySchemaTests {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    private InventoryFixture fx;

    @BeforeEach
    void network() {
        fx = new InventoryFixture(jdbc, LocalDate.of(2027, 1, 4));
    }

    @Test
    void overlappingSegmentsOnOneSeatAreRefused() {
        allocate("S1-1", 0, 2, "GENERAL", "CNF", 1, "CONFIRMED");

        assertRejected(() -> allocate("S1-1", 1, 3, "GENERAL", "CNF", 1, "CONFIRMED"));
        assertRejected(() -> allocate("S1-1", 0, 4, "GENERAL", "CNF", 1, "HELD"));   // a hold counts too
    }

    @Test
    void touchingSegmentsShareASeat() {
        // Off at stop 2, on at stop 2: the classic Delhi -> Gwalior, Gwalior -> Bhopal case.
        allocate("S1-1", 0, 2, "GENERAL", "CNF", 1, "CONFIRMED");

        assertThatCode(() -> {
            allocate("S1-1", 2, 4, "GENERAL", "CNF", 1, "CONFIRMED");
            allocate("S1-4", 1, 3, "GENERAL", "CNF", 1, "CONFIRMED");      // another seat is independent
        }).doesNotThrowAnyException();
    }

    @Test
    void finishedAllocationsFreeTheSeat() {
        for (String status : List.of("RELEASED", "EXPIRED", "CANCELLED")) {
            allocate("S1-2", 0, 4, "GENERAL", "CNF", 1, status);
        }
        assertThatCode(() -> allocate("S1-2", 0, 4, "GENERAL", "CNF", 1, "CONFIRMED")).doesNotThrowAnyException();
    }

    @Test
    void anRacBerthTakesTwoPassengersButNotThree() {
        allocate("S1-3", 0, 4, "GENERAL", "RAC", 1, "CONFIRMED");
        allocate("S1-3", 0, 4, "GENERAL", "RAC", 2, "CONFIRMED");

        assertRejected(() -> allocate("S1-3", 1, 2, "GENERAL", "RAC", 1, "CONFIRMED"));
    }

    @Test
    void aConfirmedPassengerCannotBeGivenAnRacBerth() {
        assertRejected(() -> allocate("S1-3", 0, 1, "GENERAL", "CNF", 1, "CONFIRMED"));
    }

    @Test
    void anRacAllocationNeedsAnRacBerth() {
        assertRejected(() -> allocate("S1-1", 0, 1, "GENERAL", "RAC", 1, "CONFIRMED"));
    }

    @Test
    void generalAndTatkalInventoryCannotBeMixed() {
        // S2 seats 1-2 are Tatkal seats.
        assertRejected(() -> allocate("S2-1", 0, 1, "GENERAL", "CNF", 1, "CONFIRMED"));
        assertThatCode(() -> allocate("S2-1", 0, 1, "TATKAL", "CNF", 1, "CONFIRMED")).doesNotThrowAnyException();
    }

    @Test
    void aSeatOfAnotherTrainsCompositionIsRefused() {
        InventoryFixture other = new InventoryFixture(jdbc, LocalDate.of(2027, 1, 4));

        assertRejected(() -> jdbc.update("""
                INSERT INTO seat_allocation (run_id, composition_id, composition_seat_id, quota, rac_berth, slot,
                    from_seq, to_seq, kind, status, created_at, updated_at)
                VALUES (?, ?, ?, 'GENERAL', false, 1, 0, 1, 'CNF', 'CONFIRMED', now(), now())""",
                fx.runId, other.compositionId, other.seat("S1-1")));
    }

    @Test
    void malformedAllocationsAreRefused() {
        assertRejected(() -> allocate("S1-1", 2, 2, "GENERAL", "CNF", 1, "CONFIRMED"));   // empty range
        assertRejected(() -> allocate("S1-1", 3, 1, "GENERAL", "CNF", 1, "CONFIRMED"));   // backwards
        assertRejected(() -> jdbc.update("""
                INSERT INTO seat_allocation (run_id, composition_id, composition_seat_id, quota, rac_berth, slot,
                    from_seq, to_seq, kind, status, created_at, updated_at)
                VALUES (?, ?, ?, 'GENERAL', false, 1, 0, 1, 'CNF', 'HELD', now(), now())""",   // a hold without an end
                fx.runId, fx.compositionId, fx.seat("S1-1")));
        assertRejected(() -> allocate("S1-1", 0, 1, "GENERAL", "CNF", 2, "CONFIRMED"));   // slot 2 is for RAC only
    }

    @Test
    void twentySimultaneousClaimsOnOneSeatProduceExactlyOneWinner() throws Exception {
        List<Boolean> results = race(20, i -> allocateInOwnTransaction("S1-4", 0, 3));

        assertThat(results).filteredOn(ok -> ok).hasSize(1);
        assertThat(activeOn("S1-4")).isEqualTo(1);
    }

    @Test
    void simultaneousClaimsOnNonOverlappingSegmentsAllSucceed() throws Exception {
        // Four passengers each want one segment of the same seat: no conflict, all four win.
        List<Boolean> results = race(4, i -> allocateInOwnTransaction("S1-2", i, i + 1));

        assertThat(results).containsOnly(true);
        assertThat(activeOn("S1-2")).isEqualTo(4);
    }

    // ---- helpers --------------------------------------------------------------------------

    private interface Claim {
        boolean run(int index);
    }

    private static List<Boolean> race(int threads, Claim claim) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Boolean> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    return claim.run(index);
                }));
            }
            start.countDown();
            for (Future<Boolean> f : futures) {
                results.add(f.get());
            }
        }
        return results;
    }

    private boolean allocateInOwnTransaction(String seat, int from, int to) {
        try {
            transactions.executeWithoutResult(tx -> allocate(seat, from, to, "GENERAL", "CNF", 1, "CONFIRMED"));
            return true;
        } catch (DataIntegrityViolationException ex) {
            return false;
        }
    }

    private int activeOn(String seat) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM seat_allocation
                WHERE run_id = ? AND composition_seat_id = ? AND status IN ('HELD', 'CONFIRMED')""",
                Integer.class, fx.runId, fx.seat(seat));
    }

    private void allocate(String seat, int from, int to, String quota, String kind, int slot, String status) {
        jdbc.update("""
                INSERT INTO seat_allocation (run_id, composition_id, composition_seat_id, quota, rac_berth, slot,
                    from_seq, to_seq, kind, status, expires_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now() + interval '5 minutes', now(), now())""",
                fx.runId, fx.compositionId, fx.seat(seat), quota, "RAC".equals(kind), slot, from, to, kind, status);
    }

    private static void assertRejected(Runnable statement) {
        assertThatThrownBy(statement::run).isInstanceOf(DataIntegrityViolationException.class);
    }
}
