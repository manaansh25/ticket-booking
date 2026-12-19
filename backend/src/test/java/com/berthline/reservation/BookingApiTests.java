package com.berthline.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.berthline.TestcontainersConfiguration;
import com.berthline.inventory.InventoryFixture;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Booking through the API on the fixture network ({@link InventoryFixture}): stations 0..4 (100 km apart),
 * sleeper coaches S1 (seats 1, 2, 4 general; 3 RAC berth) and S2 (1-2 Tatkal; 3-4 general).
 * The simulated fare for 400 km in SL is 200 per adult (400 x 0.45 + 20 reservation, no GST).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class BookingApiTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private InventoryFixture fx;
    private final LocalDate date = LocalDate.of(2027, 3, 1);
    private RequestPostProcessor asha;
    private RequestPostProcessor ravi;

    @BeforeEach
    void setUp() {
        fx = new InventoryFixture(jdbc, date);
        asha = user();
        ravi = user();
    }

    // ---- manual seat choice ---------------------------------------------------------------

    @Test
    void choosingTwoSeatsHoldsBothWithFareAndExpiry() throws Exception {
        MockHttpServletResponse response = book(asha, key(), 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 1),
                passenger("Ravi Rao", 36, "S1", 2));

        assertThat(response.getStatus()).isEqualTo(201);
        assertThat((String) json(response, "$.status")).isEqualTo("LOCKED");
        assertThat((Boolean) json(response, "$.holdActive")).isTrue();
        assertThat((List<String>) json(response, "$.passengers[*].coachCode")).containsExactly("S1", "S1");
        assertThat((List<Integer>) json(response, "$.passengers[*].seatNo")).containsExactly(1, 2);
        assertThat((List<String>) json(response, "$.passengers[*].berthType")).containsExactly("LB", "UB");
        assertThat((Double) json(response, "$.fareTotal")).isEqualTo(400.0);
        assertThat((String) json(response, "$.fare.ruleSetName")).isEqualTo("Simulated fares 2026");
        assertThat((String) json(response, "$.from.code")).isEqualTo(fx.stations.get(0));
        assertThat((List<String>) json(response, "$.history[*].to")).containsExactly("LOCKED");
        assertThat(jdbc.queryForObject("""
                SELECT extract(epoch FROM hold_expires_at - created_at)::int FROM booking WHERE public_ref = ?::uuid""",
                Integer.class, (String) json(response, "$.ref"))).isEqualTo(300);

        assertThat(activeHolds()).isEqualTo(2);
        assertThat((List<String>) json(seatMap("S1"), "$.seats[*].state")).containsExactly("HELD", "HELD", "RAC_BERTH", "AVAILABLE");
    }

    @Test
    void aTakenSeatIsNamedAndNothingIsHeld() throws Exception {
        confirmedElsewhere("S1-1", 0, 2);

        MockHttpServletResponse response = book(asha, key(), 1, 3, "MANUAL", passenger("Asha Rao", 34, "S1", 1),
                passenger("Ravi Rao", 36, "S1", 2));

        assertThat(response.getStatus()).isEqualTo(409);
        assertThat((String) json(response, "$.code")).isEqualTo("SEAT_UNAVAILABLE");
        assertThat((List<String>) json(response, "$.seats")).containsExactly("S1-1");
        // All or nothing: seat 2 was not held either, and no booking was created.
        assertThat(activeHolds()).isEqualTo(1);
        assertThat(bookingsOf(asha)).isZero();
    }

    @Test
    void aSeatFreedBeforeTheJourneyStartsCanBeChosen() throws Exception {
        confirmedElsewhere("S1-1", 0, 2);   // that passenger leaves at station 2

        assertThat(book(asha, key(), 2, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 1)).getStatus()).isEqualTo(201);
    }

    @Test
    void unsuitableSeatsAreRefusedWithEveryReason() throws Exception {
        MockHttpServletResponse response = book(asha, key(), 0, 4, "MANUAL",
                passenger("A One", 30, "S1", 3),    // RAC berth
                passenger("B Two", 30, "S2", 1),    // Tatkal seat
                passenger("C Three", 30, "S9", 1)); // no such coach

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat((List<String>) json(response, "$.issues")).containsExactly(
                "Seat S1-3 is an RAC berth and cannot be chosen.",
                "Seat S2-1 belongs to the tatkal quota.",
                "Seat S9-1 does not exist on this train.");

        MockHttpServletResponse twice = book(asha, key(), 0, 4, "MANUAL", passenger("A One", 30, "S1", 1),
                passenger("B Two", 30, "S1", 1));
        assertThat((List<String>) json(twice, "$.issues")).containsExactly("Seat S1-1 is chosen twice.");
    }

    @Test
    void anExpiredHoldDoesNotBlockTheSeat() throws Exception {
        jdbc.update("""
                INSERT INTO seat_allocation (run_id, composition_id, composition_seat_id, quota, rac_berth, slot, from_seq,
                    to_seq, kind, status, expires_at, created_at, updated_at)
                VALUES (?, ?, ?, 'GENERAL', false, 1, 0, 4, 'CNF', 'HELD', clock_timestamp() - interval '1 minute', now(), now())""",
                fx.runId, fx.compositionId, fx.seat("S1-4"));

        assertThat(book(asha, key(), 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 4)).getStatus()).isEqualTo(201);
    }

    // ---- automatic allocation -------------------------------------------------------------

    @Test
    void automaticAllocationFindsFreeGeneralSeats() throws Exception {
        confirmedElsewhere("S1-1", 0, 4);

        MockHttpServletResponse response = book(asha, key(), 0, 4, "AUTO", passenger("Asha Rao", 34, null, null),
                passenger("Ravi Rao", 36, null, null));

        assertThat(response.getStatus()).isEqualTo(201);
        List<String> seats = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            seats.add((String) json(response, "$.passengers[" + i + "].coachCode") + "-" + (Integer) json(response, "$.passengers[" + i + "].seatNo"));
        }
        // General, not RAC, not Tatkal, not already taken; together in one coach where possible.
        assertThat(seats).doesNotContain("S1-1", "S1-3", "S2-1", "S2-2").doesNotHaveDuplicates();
        assertThat(seats.stream().map(s -> s.substring(0, 2)).distinct()).hasSize(1);
    }

    @Test
    void confirmedOnlyBookingSaysHowManySeatsAreLeft() throws Exception {
        MockHttpServletResponse response = send(post("/api/v1/bookings").with(asha).header("Idempotency-Key", key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(fx, date.toString(), 0, 4, "AUTO", passenger("A", 30, null, null), passenger("B", 30, null, null),
                        passenger("C", 30, null, null), passenger("D", 30, null, null), passenger("E", 30, null, null),
                        passenger("F", 30, null, null)).replace("\"allocationMode\"", "\"confirmedOnly\":true,\"allocationMode\"")));

        assertThat(response.getStatus()).isEqualTo(409);
        assertThat((String) json(response, "$.code")).isEqualTo("NOT_ENOUGH_SEATS");
        assertThat((Integer) json(response, "$.available")).isEqualTo(5);
    }

    // ---- races ----------------------------------------------------------------------------

    @Test
    void tenPeopleChoosingTheSameSeatAtOnceGetOneBooking() throws Exception {
        List<Integer> statuses = inParallel(10, i -> book(user(), key(), 0, 4, "MANUAL",
                passenger("Racer " + (char) ('A' + i), 30, "S1", 4)).getStatus());

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(9);
        assertThat(activeHolds()).isEqualTo(1);
    }

    @Test
    void eightAutomaticBookingsAtOnceGetFiveSeatsTwoRacPlacesAndOneWaitingNumber() throws Exception {
        List<Integer> statuses = inParallel(8, i -> book(user(), key(), 0, 4, "AUTO",
                passenger("Racer " + (char) ('A' + i), 30, null, null)).getStatus());

        assertThat(statuses).containsOnly(201);
        assertThat(jdbc.queryForObject("""
                SELECT count(DISTINCT composition_seat_id) FROM seat_allocation WHERE run_id = ? AND status = 'HELD' AND kind = 'CNF'""",
                Integer.class, fx.runId)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM seat_allocation WHERE run_id = ? AND status = 'HELD' AND kind = 'RAC'",
                Integer.class, fx.runId)).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT wl_no FROM waitlist_entry WHERE run_id = ?", Integer.class, fx.runId)).containsExactly(1);
    }

    // ---- idempotency ----------------------------------------------------------------------

    @Test
    void retryingWithTheSameKeyReturnsTheFirstBooking() throws Exception {
        String key = key();
        MockHttpServletResponse first = book(asha, key, 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 1));
        MockHttpServletResponse retry = book(asha, key, 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 1));

        assertThat(retry.getStatus()).isEqualTo(201);
        assertThat(retry.getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat((String) json(retry, "$.ref")).isEqualTo(json(first, "$.ref"));
        assertThat(bookingsOf(asha)).isEqualTo(1);
    }

    @Test
    void aKeyCannotBeReusedForADifferentRequestAndIsRequired() throws Exception {
        String key = key();
        book(asha, key, 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 1));

        MockHttpServletResponse different = book(asha, key, 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 2));
        assertThat(different.getStatus()).isEqualTo(422);
        assertThat((String) json(different, "$.code")).isEqualTo("IDEMPOTENCY_KEY_REUSED");

        MockHttpServletResponse missing = book(asha, null, 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 2));
        assertThat(missing.getStatus()).isEqualTo(400);
        assertThat((String) json(missing, "$.code")).isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
    }

    @Test
    void aFailedAttemptCanBeRetriedWithItsKey() throws Exception {
        String key = key();
        confirmedElsewhere("S1-4", 0, 4);
        assertThat(book(asha, key, 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 4)).getStatus()).isEqualTo(409);

        jdbc.update("UPDATE seat_allocation SET status = 'CANCELLED' WHERE run_id = ? AND composition_seat_id = ?",
                fx.runId, fx.seat("S1-4"));
        assertThat(book(asha, key, 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 4)).getStatus()).isEqualTo(201);
    }

    @Test
    void twoUsersMayUseTheSameKey() throws Exception {
        String key = key();
        assertThat(book(asha, key, 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 1)).getStatus()).isEqualTo(201);
        assertThat(book(ravi, key, 0, 4, "MANUAL", passenger("Ravi Rao", 36, "S1", 2)).getStatus()).isEqualTo(201);
    }

    // ---- reading and releasing -------------------------------------------------------------

    @Test
    void usersSeeOnlyTheirOwnBookings() throws Exception {
        String ref = json(book(asha, key(), 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 1)), "$.ref");

        assertThat((Integer) json(send(get("/api/v1/bookings").with(asha)), "$.totalElements")).isEqualTo(1);
        assertThat((Integer) json(send(get("/api/v1/bookings").with(ravi)), "$.totalElements")).isZero();
        assertThat(send(get("/api/v1/bookings/" + ref).with(asha)).getStatus()).isEqualTo(200);
        assertThat(send(get("/api/v1/bookings/" + ref).with(ravi)).getStatus()).as("not 403: no probing").isEqualTo(404);
        assertThat(send(get("/api/v1/bookings/not-a-ref").with(asha)).getStatus()).isEqualTo(404);
        assertThat(send(get("/api/v1/bookings")).getStatus()).isEqualTo(401);
    }

    @Test
    void releasingAHoldFreesTheSeatsAtOnce() throws Exception {
        String ref = json(book(asha, key(), 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 1)), "$.ref");

        assertThat(send(delete("/api/v1/bookings/" + ref + "/hold").with(ravi)).getStatus()).isEqualTo(404);
        MockHttpServletResponse released = send(delete("/api/v1/bookings/" + ref + "/hold").with(asha));

        assertThat((String) json(released, "$.status")).isEqualTo("EXPIRED");
        assertThat((List<String>) json(released, "$.history[*].reason")).containsExactly("SEATS_HELD", "RELEASED_BY_USER");
        assertThat(activeHolds()).isZero();
        assertThat(book(ravi, key(), 0, 4, "MANUAL", passenger("Ravi Rao", 36, "S1", 1)).getStatus()).isEqualTo(201);
        assertThat(send(delete("/api/v1/bookings/" + ref + "/hold").with(asha)).getStatus()).isEqualTo(409);
    }

    // ---- booking window and quota ---------------------------------------------------------

    @Test
    void bookingOpensOnlyAtItsTimeAndClosesAtDeparture() throws Exception {
        jdbc.update("UPDATE train_run SET booking_opens_at = now() + interval '1 day' WHERE id = ?", fx.runId);
        MockHttpServletResponse early = book(asha, key(), 0, 4, "MANUAL", passenger("Asha Rao", 34, "S1", 1));
        assertThat((String) json(early, "$.code")).isEqualTo("BOOKING_NOT_OPEN");

        InventoryFixture past = new InventoryFixture(jdbc, LocalDate.of(2020, 1, 6));
        MockHttpServletResponse late = send(post("/api/v1/bookings").with(asha).header("Idempotency-Key", key())
                .contentType(MediaType.APPLICATION_JSON).content(body(past, "2020-01-06", 0, 4, "MANUAL",
                        passenger("Asha Rao", 34, "S1", 1))));
        assertThat((String) json(late, "$.code")).isEqualTo("TRAIN_DEPARTED");
    }

    @Test
    void tatkalForADistantTrainIsNotOpenYetAndInvalidPassengersAreRefused() throws Exception {
        MockHttpServletResponse tatkal = send(post("/api/v1/bookings").with(asha).header("Idempotency-Key", key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(fx, date.toString(), 0, 4, "AUTO", passenger("Asha Rao", 34, null, null)).replace("\"GENERAL\"", "\"TATKAL\"")));
        // The fixture train starts in 2027: its Tatkal window (the day before, by default) has not opened.
        assertThat((String) json(tatkal, "$.code")).isEqualTo("TATKAL_NOT_OPEN");

        MockHttpServletResponse infant = book(asha, key(), 0, 4, "AUTO", passenger("Baby Rao", 2, null, null));
        assertThat(infant.getStatus()).isEqualTo(400);
        assertThat((String) json(infant, "$.errors[0].field")).isEqualTo("passengers[0].age");
    }

    // ---- helpers --------------------------------------------------------------------------

    private RequestPostProcessor user() {
        long id = jdbc.queryForObject("""
                INSERT INTO app_user (email, password_hash, full_name, role, status, created_at, updated_at)
                VALUES (?, 'x', 'Traveller', 'USER', 'ACTIVE', now(), now()) RETURNING id""",
                Long.class, "user-" + UUID.randomUUID() + "@example.test");
        return jwt().jwt(j -> j.subject(String.valueOf(id))).authorities(AuthorityUtils.createAuthorityList("ROLE_USER"));
    }

    private int bookingsOf(RequestPostProcessor user) throws Exception {
        return json(send(get("/api/v1/bookings").with(user)), "$.totalElements");
    }

    private static String passenger(String name, int age, String coach, Integer seat) {
        return "{\"name\":\"%s\",\"age\":%d,\"gender\":\"F\"%s}".formatted(name, age,
                coach == null ? "" : ",\"seat\":{\"coachCode\":\"" + coach + "\",\"seatNo\":" + seat + "}");
    }

    private String body(InventoryFixture network, String journeyDate, int from, int to, String mode, String... passengers) {
        return """
                {"train":"%s","from":"%s","to":"%s","date":"%s","travelClass":"SL","quota":"GENERAL",
                 "allocationMode":"%s","passengers":[%s]}""".formatted(network.trainNumber, network.stations.get(from),
                network.stations.get(to), journeyDate, mode, String.join(",", passengers));
    }

    private MockHttpServletResponse book(RequestPostProcessor who, String key, int from, int to, String mode,
            String... passengers) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/v1/bookings").with(who).contentType(MediaType.APPLICATION_JSON)
                .content(body(fx, date.toString(), from, to, mode, passengers));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return send(request);
    }

    private MockHttpServletResponse seatMap(String coach) throws Exception {
        return send(get("/api/v1/runs/" + fx.runId + "/coaches/" + coach + "/seat-map")
                .param("from", fx.stations.get(0)).param("to", fx.stations.get(4)));
    }

    private void confirmedElsewhere(String seat, int from, int to) {
        jdbc.update("""
                INSERT INTO seat_allocation (run_id, composition_id, composition_seat_id, quota, rac_berth, slot, from_seq,
                    to_seq, kind, status, created_at, updated_at)
                VALUES (?, ?, ?, 'GENERAL', false, 1, ?, ?, 'CNF', 'CONFIRMED', now(), now())""",
                fx.runId, fx.compositionId, fx.seat(seat), from, to);
    }

    private int activeHolds() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM seat_allocation WHERE run_id = ? AND status IN ('HELD', 'CONFIRMED')""",
                Integer.class, fx.runId);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private interface Task<T> {
        T run(int index) throws Exception;
    }

    private static <T> List<T> inParallel(int threads, Task<T> task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                Callable<T> call = () -> {
                    start.await();
                    return task.run(index);
                };
                futures.add(pool.submit(call));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get());
            }
            return results;
        }
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static <T> T json(MockHttpServletResponse response, String path) throws Exception {
        return JsonPath.read(response.getContentAsString(), path);
    }
}
