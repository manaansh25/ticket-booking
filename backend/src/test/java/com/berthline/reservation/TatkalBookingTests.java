package com.berthline.reservation;

import static com.berthline.reservation.BookingTestSupport.inParallel;
import static com.berthline.reservation.BookingTestSupport.json;
import static com.berthline.reservation.BookingTestSupport.passenger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.berthline.TestcontainersConfiguration;
import com.berthline.inventory.InventoryFixture;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Tatkal on the fixture network: coach S2 seats 1-2 are the only Tatkal seats (sleeper, non-AC policy).
 * Trains leave their origin tomorrow; each test sets the policy it needs. Simulated fare for 400 km
 * in SL: base 180 + reservation 20 + Tatkal charge (30% of 180 = 54, raised to the 100 minimum) = 300.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class TatkalBookingTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private final LocalDate tomorrow = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1);
    private InventoryFixture fx;
    private BookingTestSupport t;
    private RequestPostProcessor asha;

    @BeforeEach
    void openTatkal() {
        policy(1, "00:00", 4, false, true);   // opened today at midnight for tomorrow's trains
        fx = new InventoryFixture(jdbc, tomorrow);
        t = new BookingTestSupport(mvc, jdbc, fx);
        asha = t.newUser();
    }

    @Test
    void tatkalGivesTatkalSeatsAtTheTatkalFare() throws Exception {
        MockHttpServletResponse response = t.tatkal(asha, "AUTO", passenger("Asha Rao", 34, null, null), passenger("Mira Rao", 8, null, null));

        assertThat(response.getStatus()).isEqualTo(201);
        assertThat((String) json(response, "$.quota")).isEqualTo("TATKAL");
        assertThat((List<String>) json(response, "$.passengers[*].coachCode")).containsOnly("S2");
        assertThat((List<Integer>) json(response, "$.passengers[*].seatNo")).containsExactlyInAnyOrder(1, 2);
        assertThat((Double) json(response, "$.fare.passengers[0].tatkalCharge")).isEqualTo(100.0);
        // No child concession in Tatkal: the 8-year-old pays the same 300 as the adult.
        assertThat((List<Double>) json(response, "$.passengers[*].fare")).containsExactly(300.0, 300.0);
        assertThat(jdbc.queryForList("SELECT DISTINCT quota FROM seat_allocation WHERE run_id = ?", String.class, fx.runId))
                .containsExactly("TATKAL");
    }

    @Test
    void tatkalSeatsCannotBeChosen() throws Exception {
        MockHttpServletResponse response = t.tatkal(asha, "MANUAL", passenger("Asha Rao", 34, "S2", 1));

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat((String) json(response, "$.code")).isEqualTo("TATKAL_AUTO_ONLY");
    }

    @Test
    void tatkalOpensAtItsTimeNotBefore() throws Exception {
        policy(0, "00:00", 4, false, true);   // opens on the day the train starts: tomorrow

        MockHttpServletResponse response = t.tatkal(asha, "AUTO", passenger("Asha Rao", 34, null, null));

        assertThat(response.getStatus()).isEqualTo(409);
        assertThat((String) json(response, "$.code")).isEqualTo("TATKAL_NOT_OPEN");
        assertThat((String) json(response, "$.opensAt")).startsWith(tomorrow.minusDays(1) + "T18:30"); // 00:00 India = 18:30 UTC
    }

    @Test
    void policyLimitsAreEnforced() throws Exception {
        MockHttpServletResponse five = t.tatkal(asha, "AUTO", passenger("A", 30, null, null), passenger("B", 30, null, null),
                passenger("C", 30, null, null), passenger("D", 30, null, null), passenger("E", 30, null, null));
        assertThat((String) json(five, "$.detail")).contains("at most 4");

        policy(1, "00:00", 4, true, true);
        assertThat((String) json(t.tatkal(asha, "AUTO", passenger("Asha Rao", 34, null, null)), "$.code")).isEqualTo("TATKAL_NOT_ELIGIBLE");
        jdbc.update("UPDATE app_user SET tatkal_verified = true WHERE id = (SELECT max(id) FROM app_user)");
        assertThat(t.tatkal(asha, "AUTO", passenger("Asha Rao", 34, null, null)).getStatus()).isEqualTo(201);

        policy(1, "00:00", 4, false, false);
        assertThat((String) json(t.tatkal(t.newUser(), "AUTO", passenger("Ravi Rao", 36, null, null)), "$.code"))
                .isEqualTo("QUOTA_NOT_AVAILABLE");
    }

    @Test
    void tatkalHasItsOwnWaitingListAndNeverTouchesGeneralSeats() throws Exception {
        t.tatkal(asha, "AUTO", passenger("Ana", 30, null, null), passenger("Bela", 30, null, null)); // both Tatkal seats

        MockHttpServletResponse waiting = t.tatkal(t.newUser(), "AUTO", passenger("Cara", 30, null, null));
        assertThat((List<String>) json(waiting, "$.passengers[*].status")).containsExactly("WL");
        assertThat((List<Integer>) json(waiting, "$.passengers[*].wlNo")).containsExactly(1);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM seat_allocation WHERE run_id = ? AND quota = 'GENERAL'",
                Integer.class, fx.runId)).as("general seats untouched").isZero();
        assertThat(jdbc.queryForList("SELECT quota FROM waitlist_entry WHERE run_id = ?", String.class, fx.runId))
                .containsExactly("TATKAL");
        // A general booking is unaffected and starts from its own seats.
        assertThat((List<String>) json(t.book(asha, 0, 4, "AUTO", false, passenger("Dina", 30, null, null)), "$.passengers[*].status"))
                .containsExactly("CNF");
    }

    @Test
    void aClassTheTrainDoesNotHaveIsRefusedNotWaitlisted() throws Exception {
        MockHttpServletResponse general = t.bookIn(asha, 0, 4, "AUTO", false, "GENERAL", "3A", passenger("Asha Rao", 34, null, null));
        MockHttpServletResponse tatkal = t.bookIn(asha, 0, 4, "AUTO", false, "TATKAL", "3A", passenger("Asha Rao", 34, null, null));

        assertThat((String) json(general, "$.code")).isEqualTo("CLASS_NOT_ON_TRAIN");
        assertThat((String) json(tatkal, "$.code")).isEqualTo("CLASS_NOT_ON_TRAIN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM waitlist_entry WHERE run_id = ?", Integer.class, fx.runId)).isZero();
    }

    @Test
    void tatkalAttemptsAreRateLimitedPerUser() throws Exception {
        RequestPostProcessor hammer = t.newUser();
        for (int i = 0; i < 10; i++) {
            assertThat(t.tatkal(hammer, "MANUAL", passenger("Asha Rao", 34, "S2", 1)).getStatus()).isEqualTo(400);
        }
        MockHttpServletResponse limited = t.tatkal(hammer, "AUTO", passenger("Asha Rao", 34, null, null));

        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat((String) json(limited, "$.code")).isEqualTo("TOO_MANY_ATTEMPTS");
        assertThat(t.tatkal(t.newUser(), "AUTO", passenger("Ravi Rao", 36, null, null)).getStatus()).as("others unaffected").isEqualTo(201);
    }

    /**
     * Scenario 11: the opening-minute rush. 300 people ask at once for one Tatkal berth each on a coach
     * with 24 Tatkal berths. Exactly 24 are confirmed, the next 100 join the Tatkal waiting list numbered
     * 1 to 100 without gaps, the rest are refused, and no general seat is touched.
     */
    @Test
    void theOpeningRush() throws Exception {
        InventoryFixture coach = InventoryFixture.largeSleeperWithTatkal(jdbc, tomorrow, 24);
        BookingTestSupport rush = new BookingTestSupport(mvc, jdbc, coach);
        List<RequestPostProcessor> people = IntStream.range(0, 300).mapToObj(i -> rush.newUser()).toList();

        long started = System.nanoTime();
        List<Integer> statuses = inParallel(300, i -> rush.tatkal(people.get(i), "AUTO",
                passenger("Rush " + (char) ('A' + i / 26 % 26) + (char) ('a' + i % 26), 30, null, null)).getStatus());
        double seconds = (System.nanoTime() - started) / 1e9;

        int confirmed = jdbc.queryForObject("""
                SELECT count(DISTINCT composition_seat_id) FROM seat_allocation WHERE run_id = ? AND status = 'HELD'""",
                Integer.class, coach.runId);
        List<Integer> waiting = jdbc.queryForList("SELECT wl_no FROM waitlist_entry WHERE run_id = ? ORDER BY wl_no",
                Integer.class, coach.runId);
        System.out.printf("Tatkal rush: 300 requests in %.1f s; %d confirmed, %d waiting, %d refused%n", seconds, confirmed,
                waiting.size(), statuses.stream().filter(s -> s == 409).count());

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(124);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(176);
        assertThat(confirmed).isEqualTo(24);
        assertThat(waiting).isEqualTo(IntStream.rangeClosed(1, 100).boxed().toList());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM seat_allocation WHERE run_id = ? AND quota = 'GENERAL'",
                Integer.class, coach.runId)).isZero();
        assertThat(rush.overlapViolations()).isZero();
    }

    @Test
    void administratorsEditThePolicyAndEveryoneCanReadIt() throws Exception {
        MockHttpServletResponse policies = t.send(get("/api/v1/tatkal/policies"));
        assertThat((List<String>) json(policies, "$[*].classGroup")).containsExactly("AC", "NON_AC");
        int version = json(policies, "$[1].version");

        long adminId = jdbc.queryForObject("""
                INSERT INTO app_user (email, password_hash, full_name, role, status, created_at, updated_at)
                VALUES (?, 'x', 'Admin', 'ADMIN', 'ACTIVE', now(), now()) RETURNING id""", Long.class,
                "admin-" + UUID.randomUUID() + "@example.test");
        RequestPostProcessor admin = jwt().jwt(j -> j.subject(String.valueOf(adminId)))
                .authorities(AuthorityUtils.createAuthorityList("ROLE_ADMIN"));
        String body = """
                {"opensDaysBefore":1,"opensAt":"11:00","maxPassengers":4,"requiresVerifiedUser":false,
                 "refundOnConfirmedCancel":false,"active":true,"version":%d}""";

        MockHttpServletResponse updated = t.send(put("/api/v1/admin/tatkal-policies/non_ac").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content(body.formatted(version)));
        assertThat((String) json(updated, "$.opensAt")).isEqualTo("11:00:00");
        assertThat(t.send(put("/api/v1/admin/tatkal-policies/NON_AC").with(admin).contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted(version))).getStatus()).as("stale version").isEqualTo(409);
        assertThat(t.send(put("/api/v1/admin/tatkal-policies/NON_AC").with(asha).contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted(version + 1))).getStatus()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'TATKAL_POLICY_UPDATED' AND actor_id = ?",
                Integer.class, adminId)).isEqualTo(1);
    }

    private void policy(int daysBefore, String opensAt, int maxPassengers, boolean verifiedOnly, boolean active) {
        jdbc.update("""
                UPDATE tatkal_policy SET opens_days_before = ?, opens_at_time = ?::time, max_passengers = ?,
                    requires_verified_user = ?, active = ?""", daysBefore, opensAt, maxPassengers, verifiedOnly, active);
    }
}
