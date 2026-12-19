package com.berthline.reservation;

import static com.berthline.reservation.BookingTestSupport.inParallel;
import static com.berthline.reservation.BookingTestSupport.json;
import static com.berthline.reservation.BookingTestSupport.passenger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.berthline.TestcontainersConfiguration;
import com.berthline.inventory.InventoryFixture;
import com.berthline.reservation.application.BookingCommand;
import com.berthline.reservation.application.BookingService;
import com.berthline.reservation.domain.AllocationMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The concurrency scenarios of docs/ARCHITECTURE.md section 16, through the real booking API
 * against PostgreSQL. Every scenario ends by checking the one invariant that matters: no two
 * active allocations ever overlap on the same seat and place.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ConcurrencyScenarioTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    BookingService bookingService;

    /** Scenario 1: two users lock the same seat at the same moment. */
    @Test
    void twoUsersOneSeat() throws Exception {
        BookingTestSupport t = network(LocalDate.of(2027, 7, 5));

        List<Integer> statuses = inParallel(2, i -> t.book(t.newUser(), 0, 4, "MANUAL", false,
                passenger("Racer " + (char) ('A' + i), 30, "S1", 1)).getStatus());

        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        assertThat(t.overlapViolations()).isZero();
    }

    /** Scenario 2: a hundred users want one seat. */
    @Test
    void aHundredUsersOneSeat() throws Exception {
        BookingTestSupport t = network(LocalDate.of(2027, 7, 6));

        List<Integer> statuses = inParallel(100, i -> t.book(t.newUser(), 0, 4, "MANUAL", false,
                passenger("Racer " + letters(i), 30, "S1", 4)).getStatus());

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(99);
        assertThat(t.overlapViolations()).isZero();
    }

    /**
     * Scenario 3: five hundred simultaneous requests on one 72-berth coach, half choosing a random
     * berth, half asking for automatic allocation. Whatever the mix of outcomes, the coach is never
     * oversold: at most 63 confirmed berths, at most 2 passengers per RAC berth, one waiting list
     * numbered without duplicates.
     */
    @Test
    void fiveHundredRequestsOnOneCoach() throws Exception {
        InventoryFixture fx = InventoryFixture.largeSleeper(jdbc, LocalDate.of(2027, 7, 7));
        BookingTestSupport t = new BookingTestSupport(mvc, jdbc, fx);
        List<RequestPostProcessor> users = IntStream.range(0, 20).mapToObj(i -> t.newUser()).toList();
        Random random = new Random(42);
        List<Integer> seats = IntStream.range(0, 500).map(i -> 1 + random.nextInt(72)).boxed().toList();

        long started = System.nanoTime();
        List<Integer> statuses = inParallel(500, i -> {
            RequestPostProcessor who = users.get(i % users.size());
            return i % 2 == 0
                    ? t.book(who, 0, 4, "MANUAL", false, passenger("Manual " + letters(i), 30, "S1", seats.get(i))).getStatus()
                    : t.book(who, 0, 4, "AUTO", false, passenger("Auto " + letters(i), 30, null, null)).getStatus();
        });
        double seconds = (System.nanoTime() - started) / 1e9;

        Map<String, Object> counts = jdbc.queryForMap("""
                SELECT count(*) FILTER (WHERE kind = 'CNF') AS cnf,
                       count(DISTINCT composition_seat_id) FILTER (WHERE kind = 'CNF') AS cnf_seats,
                       count(*) FILTER (WHERE kind = 'RAC') AS rac
                FROM seat_allocation WHERE run_id = ? AND status IN ('HELD', 'CONFIRMED')""", fx.runId);
        List<Integer> waitingNumbers = jdbc.queryForList(
                "SELECT wl_no FROM waitlist_entry WHERE run_id = ? ORDER BY wl_no", Integer.class, fx.runId);
        long succeeded = statuses.stream().filter(s -> s == 201).count();
        System.out.printf("500 requests in %.1f s (%.0f/s): %d booked, %d refused; CNF %s, RAC %s, WL %d%n",
                seconds, 500 / seconds, succeeded, 500 - succeeded, counts.get("cnf"), counts.get("rac"), waitingNumbers.size());

        assertThat(statuses).allMatch(s -> s == 201 || s == 409 || s == 400);
        assertThat(t.overlapViolations()).isZero();
        assertThat((Long) counts.get("cnf")).isEqualTo((Long) counts.get("cnf_seats")).isLessThanOrEqualTo(63);
        assertThat((Long) counts.get("rac")).isLessThanOrEqualTo(18);
        assertThat(waitingNumbers).doesNotHaveDuplicates()
                .isEqualTo(IntStream.rangeClosed(1, waitingNumbers.size()).boxed().toList());
        // Every successful booking holds exactly its passengers' places.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM booking b
                WHERE b.run_id = ? AND (SELECT count(*) FROM booking_passenger p WHERE p.booking_id = b.id AND p.status IN ('CNF', 'RAC'))
                   <> (SELECT count(*) FROM seat_allocation a WHERE a.booking_id = b.id AND a.status = 'HELD')""",
                Integer.class, fx.runId)).isZero();
        assertThat(succeeded).isEqualTo(jdbc.queryForObject("SELECT count(*) FROM booking WHERE run_id = ?", Long.class, fx.runId));
    }

    /** Scenario 4: overlapping journeys on one seat at the same moment: only one can have it. */
    @Test
    void overlappingJourneysOneSeat() throws Exception {
        BookingTestSupport t = network(LocalDate.of(2027, 7, 8));

        List<Integer> statuses = inParallel(2, i -> t.book(t.newUser(), i, i + 2, "MANUAL", false,  // [0,2) and [1,3)
                passenger("Racer " + (char) ('A' + i), 30, "S1", 1)).getStatus());

        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        assertThat(t.overlapViolations()).isZero();
    }

    /** Scenario 5: back-to-back journeys on one seat at the same moment: both get it. */
    @Test
    void backToBackJourneysShareASeat() throws Exception {
        BookingTestSupport t = network(LocalDate.of(2027, 7, 9));

        List<Integer> statuses = inParallel(4, i -> t.book(t.newUser(), i, i + 1, "MANUAL", false,  // [0,1) [1,2) [2,3) [3,4)
                passenger("Racer " + (char) ('A' + i), 30, "S1", 2)).getStatus());

        assertThat(statuses).containsOnly(201);
        assertThat(t.overlapViolations()).isZero();
    }

    /** Scenario 9: two multi-seat bookings sharing one seat: one wins whole, the other holds nothing. */
    @Test
    void multiSeatBookingsAreAllOrNothing() throws Exception {
        BookingTestSupport t = network(LocalDate.of(2027, 7, 12));

        List<MockHttpServletResponse> responses = inParallel(2, i -> i == 0
                ? t.book(t.newUser(), 0, 4, "MANUAL", false, passenger("Ana", 30, "S1", 1), passenger("Bela", 30, "S1", 2))
                : t.book(t.newUser(), 0, 4, "MANUAL", false, passenger("Cara", 30, "S1", 2), passenger("Dina", 30, "S1", 4)));

        assertThat(responses.stream().map(MockHttpServletResponse::getStatus)).containsExactlyInAnyOrder(201, 409);
        MockHttpServletResponse winner = responses.stream().filter(r -> r.getStatus() == 201).findFirst().orElseThrow();
        List<Integer> winningSeats = json(winner, "$.passengers[*].seatNo");
        List<Integer> held = jdbc.queryForList("""
                SELECT ls.seat_no FROM seat_allocation sa JOIN composition_seat cs ON cs.id = sa.composition_seat_id
                JOIN layout_seat ls ON ls.id = cs.layout_seat_id WHERE sa.run_id = (SELECT run_id FROM booking WHERE public_ref = ?::uuid)
                  AND sa.status = 'HELD' ORDER BY ls.seat_no""", Integer.class, (String) json(winner, "$.ref"));
        assertThat(held).as("only the winner's seats are held").containsExactlyInAnyOrderElementsOf(winningSeats);
        assertThat(t.overlapViolations()).isZero();
    }

    /** Scenario 10a: a failure after the seats were inserted undoes everything. */
    @Test
    void aFailureMidBookingLeavesNoTrace() {
        InventoryFixture fx = new InventoryFixture(jdbc, LocalDate.of(2027, 7, 13));
        BookingTestSupport t = new BookingTestSupport(mvc, jdbc, fx);
        long userId = jdbc.queryForObject("""
                INSERT INTO app_user (email, password_hash, full_name, role, status, created_at, updated_at)
                VALUES (?, 'x', 'Traveller', 'USER', 'ACTIVE', now(), now()) RETURNING id""",
                Long.class, "user-" + UUID.randomUUID() + "@example.test");
        BookingCommand command = new BookingCommand(fx.trainNumber, fx.stations.get(0), fx.stations.get(4), fx.originDate, "SL",
                "GENERAL", AllocationMode.MANUAL, false,
                List.of(new BookingCommand.Passenger("Asha Rao", 34, "F", null, "S1", 1)));

        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> {
            bookingService.create(userId, command);      // booking, passenger and seat hold all written...
            throw new IllegalStateException("simulated crash before commit");
        })).hasMessage("simulated crash before commit");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking WHERE user_id = ?", Integer.class, userId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM seat_allocation WHERE run_id = ?", Integer.class, fx.runId)).isZero();
        assertThat(t.overlapViolations()).isZero();
    }

    /**
     * Scenario 10b: the database connection of a transaction holding a seat is killed mid-way (as when
     * a server dies). The half-done work vanishes, and a booking that was waiting for that seat proceeds.
     */
    @Test
    void aKilledConnectionReleasesItsSeat() throws Exception {
        InventoryFixture fx = new InventoryFixture(jdbc, LocalDate.of(2027, 7, 14));
        BookingTestSupport t = new BookingTestSupport(mvc, jdbc, fx);
        AtomicLong pid = new AtomicLong();
        CountDownLatch holding = new CountDownLatch(1);

        CompletableFuture<Void> doomed = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(tx -> {
            pid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Long.class));
            jdbc.update("""
                    INSERT INTO seat_allocation (run_id, composition_id, composition_seat_id, quota, rac_berth, slot, from_seq,
                        to_seq, kind, status, expires_at, created_at, updated_at)
                    VALUES (?, ?, ?, 'GENERAL', false, 1, 0, 4, 'CNF', 'HELD', now() + interval '5 minutes', now(), now())""",
                    fx.runId, fx.compositionId, fx.seat("S1-4"));
            holding.countDown();
            try {
                Thread.sleep(10_000);                     // "busy": still holding the uncommitted seat
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            jdbc.queryForObject("SELECT 1", Integer.class);
        }));
        assertThat(holding.await(5, TimeUnit.SECONDS)).isTrue();

        // A real booking for the same seat now waits on the uncommitted row...
        CompletableFuture<Integer> waiting = CompletableFuture.supplyAsync(() -> {
            try {
                return t.book(t.newUser(), 0, 4, "MANUAL", false, passenger("Asha Rao", 34, "S1", 4)).getStatus();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Thread.sleep(500);
        assertThat(waiting).as("blocked behind the uncommitted hold").isNotDone();

        // ...until the holder's connection is killed.
        jdbc.queryForObject("SELECT pg_terminate_backend(CAST(? AS integer))", Boolean.class, pid.get());

        assertThat(waiting.get(10, TimeUnit.SECONDS)).isEqualTo(201);
        assertThatThrownBy(() -> doomed.get(15, TimeUnit.SECONDS)).hasRootCauseInstanceOf(Exception.class);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM seat_allocation WHERE run_id = ? AND booking_id IS NULL""", Integer.class, fx.runId))
                .as("the killed transaction's hold never existed").isZero();
        assertThat(t.overlapViolations()).isZero();
    }

    private BookingTestSupport network(LocalDate date) {
        return new BookingTestSupport(mvc, jdbc, new InventoryFixture(jdbc, date));
    }

    /** Passenger names must be letters: 0 -> "Aa", 1 -> "Ab", ... */
    private static String letters(int i) {
        return "" + (char) ('A' + i / 26 % 26) + (char) ('a' + i % 26);
    }

}
