package com.berthline.reservation;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.berthline.inventory.InventoryFixture;
import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Shared helpers for booking tests on an {@link InventoryFixture} network. */
public final class BookingTestSupport {

    private final MockMvc mvc;
    private final JdbcTemplate jdbc;
    private final InventoryFixture fx;
    private final String date;

    public BookingTestSupport(MockMvc mvc, JdbcTemplate jdbc, InventoryFixture fx) {
        this.mvc = mvc;
        this.jdbc = jdbc;
        this.fx = fx;
        this.date = fx.originDate.toString();
    }

    public RequestPostProcessor newUser() {
        long id = jdbc.queryForObject("""
                INSERT INTO app_user (email, password_hash, full_name, role, status, created_at, updated_at)
                VALUES (?, 'x', 'Traveller', 'USER', 'ACTIVE', now(), now()) RETURNING id""",
                Long.class, "user-" + UUID.randomUUID() + "@example.test");
        return jwt().jwt(j -> j.subject(String.valueOf(id))).authorities(AuthorityUtils.createAuthorityList("ROLE_USER"));
    }

    public static String passenger(String name, int age, String coach, Integer seat) {
        return "{\"name\":\"%s\",\"age\":%d,\"gender\":\"F\"%s}".formatted(name, age,
                coach == null ? "" : ",\"seat\":{\"coachCode\":\"" + coach + "\",\"seatNo\":" + seat + "}");
    }

    public MockHttpServletResponse book(RequestPostProcessor who, int from, int to, String mode, boolean confirmedOnly,
            String... passengers) throws Exception {
        return bookIn(who, from, to, mode, confirmedOnly, "GENERAL", "SL", passengers);
    }

    MockHttpServletResponse tatkal(RequestPostProcessor who, String mode, String... passengers) throws Exception {
        return bookIn(who, 0, 4, mode, false, "TATKAL", "SL", passengers);
    }

    MockHttpServletResponse bookIn(RequestPostProcessor who, int from, int to, String mode, boolean confirmedOnly, String quota,
            String travelClass, String... passengers) throws Exception {
        String body = """
                {"train":"%s","from":"%s","to":"%s","date":"%s","travelClass":"%s","quota":"%s",
                 "allocationMode":"%s","confirmedOnly":%s,"passengers":[%s]}""".formatted(fx.trainNumber,
                fx.stations.get(from), fx.stations.get(to), date, travelClass, quota, mode, confirmedOnly,
                String.join(",", passengers));
        return send(post("/api/v1/bookings").with(who).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    MockHttpServletResponse confirm(RequestPostProcessor who, String ref) throws Exception {
        return send(post("/api/v1/bookings/" + ref + "/confirm-without-payment").with(who));
    }

    /** A confirmed allocation belonging to no booking (someone else's earlier ticket). */
    void occupy(String seat, int from, int to) {
        jdbc.update("""
                INSERT INTO seat_allocation (run_id, composition_id, composition_seat_id, quota, rac_berth, slot, from_seq,
                    to_seq, kind, status, created_at, updated_at)
                VALUES (?, ?, ?, 'GENERAL', false, 1, ?, ?, 'CNF', 'CONFIRMED', now(), now())""",
                fx.runId, fx.compositionId, fx.seat(seat), from, to);
    }

    /** Makes a booking's hold run out now (as if five minutes had passed). */
    public void lapse(String ref) {
        jdbc.update("""
                UPDATE seat_allocation SET expires_at = clock_timestamp() - interval '1 second'
                WHERE status = 'HELD' AND booking_id = (SELECT id FROM booking WHERE public_ref = ?::uuid)""", ref);
        jdbc.update("UPDATE booking SET hold_expires_at = clock_timestamp() - interval '1 second' WHERE public_ref = ?::uuid", ref);
    }

    /** Pairs of active allocations on one seat and place whose segments overlap. Must always be zero. */
    public int overlapViolations() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM seat_allocation a JOIN seat_allocation b
                  ON a.run_id = b.run_id AND a.composition_seat_id = b.composition_seat_id AND a.slot = b.slot AND a.id < b.id
                 AND int4range(a.from_seq, a.to_seq) && int4range(b.from_seq, b.to_seq)
                WHERE a.status IN ('HELD', 'CONFIRMED') AND b.status IN ('HELD', 'CONFIRMED')""", Integer.class);
    }

    public MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    public static <T> T json(MockHttpServletResponse response, String path) throws Exception {
        return JsonPath.read(response.getContentAsString(), path);
    }

    public interface Task<T> {
        T run(int index) throws Exception;
    }

    /** Starts every task at the same instant, to provoke real races. */
    public static <T> List<T> inParallel(int threads, Task<T> task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.run(index);
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get());
            }
            return results;
        }
    }
}
