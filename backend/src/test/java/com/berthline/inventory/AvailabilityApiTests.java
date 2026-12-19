package com.berthline.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.berthline.TestcontainersConfiguration;
import com.berthline.fleet.application.StandardCompositionService;
import com.berthline.inventory.application.RunAdminService;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Availability, coach strip and seat map over the fixture network (see {@link InventoryFixture}):
 * stations 0..4, sleeper coaches S1 (seats 1, 2, 4 general; 3 an RAC berth) and S2 (1-2 Tatkal; 3-4 general).
 * General quota therefore has 5 confirmable seats and 2 RAC places; Tatkal has 2 seats.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AvailabilityApiTests {

    private static final AtomicInteger NEXT_TRAIN = new AtomicInteger(80000);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    RunAdminService runs;

    @Autowired
    StandardCompositionService standard;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    StringRedisTemplate redis;

    private InventoryFixture fx;
    private final LocalDate date = LocalDate.of(2027, 2, 1);

    @BeforeEach
    void network() {
        fx = new InventoryFixture(jdbc, date);
    }

    @Test
    void anEmptyTrainShowsEveryConfirmableSeatAndRacPlace() throws Exception {
        MockHttpServletResponse response = availability(0, 4, "GENERAL");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat((Integer) json(response, "$.journey.runId")).isEqualTo((int) fx.runId);
        assertThat((String) json(response, "$.classes[0].travelClass")).isEqualTo("SL");
        assertThat((String) json(response, "$.classes[0].status")).isEqualTo("AVAILABLE");
        assertThat((Integer) json(response, "$.classes[0].available")).isEqualTo(5);
        assertThat((Integer) json(response, "$.classes[0].capacity")).isEqualTo(5);
        assertThat((Integer) json(response, "$.classes[0].racAvailable")).isEqualTo(2);
        assertThat((String) json(response, "$.journey.departure")).isEqualTo(date + "T08:00:00");
    }

    @Test
    void aSeatIsCountedOnlyWhereItsBookingOverlapsTheJourney() throws Exception {
        allocate("S1-1", 0, 2, "CNF", 1, "CONFIRMED", "5 minutes");

        assertThat(available(0, 4)).isEqualTo(4);  // the whole route overlaps
        assertThat(available(1, 3)).isEqualTo(4);  // partly overlaps
        assertThat(available(2, 4)).isEqualTo(5);  // starts where the booking ends: free
        assertThat(available(0, 1)).isEqualTo(4);
    }

    @Test
    void liveHoldsTakeSeatsAndExpiredHoldsDoNot() throws Exception {
        allocate("S1-1", 0, 4, "CNF", 1, "HELD", "5 minutes");
        allocate("S1-2", 0, 4, "CNF", 1, "HELD", "-1 minutes"); // expired, not yet cleaned up

        assertThat(available(0, 4)).isEqualTo(4);
    }

    @Test
    void classStatusMovesFromAvailableToRacToWaitlist() throws Exception {
        for (String seat : List.of("S1-1", "S1-2", "S1-4", "S2-3", "S2-4")) {
            allocate(seat, 0, 4, "CNF", 1, "CONFIRMED", "5 minutes");
        }
        assertThat((String) json(availability(0, 4, "GENERAL"), "$.classes[0].status")).isEqualTo("RAC");

        allocate("S1-3", 0, 4, "RAC", 1, "CONFIRMED", "5 minutes");
        allocate("S1-3", 0, 4, "RAC", 2, "CONFIRMED", "5 minutes");
        MockHttpServletResponse full = availability(0, 4, "GENERAL");
        assertThat((String) json(full, "$.classes[0].status")).isEqualTo("WAITLIST");
        assertThat((Integer) json(full, "$.classes[0].racAvailable")).isZero();
    }

    @Test
    void tatkalHasItsOwnSeats() throws Exception {
        allocate("S1-1", 0, 4, "CNF", 1, "CONFIRMED", "5 minutes"); // a general booking

        MockHttpServletResponse tatkal = availability(0, 4, "TATKAL");
        assertThat((Integer) json(tatkal, "$.classes[0].available")).isEqualTo(2);
        assertThat((Integer) json(tatkal, "$.classes[0].racAvailable")).isZero();
    }

    @Test
    void theCoachStripCountsFreeSeatsPerCoach() throws Exception {
        allocate("S1-1", 0, 4, "CNF", 1, "CONFIRMED", "5 minutes");

        MockHttpServletResponse strip = send(get("/api/v1/runs/" + fx.runId + "/coaches")
                .param("from", fx.stations.get(0)).param("to", fx.stations.get(4)));

        assertThat((List<String>) json(strip, "$.coaches[*].coachCode")).containsExactly("S1", "S2");
        assertThat((List<Integer>) json(strip, "$.coaches[*].available")).containsExactly(2, 2);
        assertThat((List<Integer>) json(strip, "$.coaches[*].inQuota")).containsExactly(3, 2);
    }

    @Test
    void theSeatMapShowsEachSeatsStateForTheSegment() throws Exception {
        allocate("S1-1", 0, 2, "CNF", 1, "CONFIRMED", "5 minutes");
        allocate("S1-2", 1, 3, "CNF", 1, "HELD", "5 minutes");
        allocate("S1-3", 0, 4, "RAC", 1, "CONFIRMED", "5 minutes");

        MockHttpServletResponse map = seatMap("S1", 0, 4, "GENERAL");
        assertThat(map.getStatus()).isEqualTo(200);
        assertThat((Integer) json(map, "$.gridRows")).isEqualTo(5);
        assertThat((List<Integer>) json(map, "$.seats[*].seatNo")).containsExactly(1, 2, 3, 4);
        assertThat((List<String>) json(map, "$.seats[*].state")).containsExactly("BOOKED", "HELD", "RAC_BERTH", "AVAILABLE");
        assertThat((Integer) json(map, "$.seats[2].racPlacesFree")).isEqualTo(1);

        // Later in the journey seat 1 is free again (its passenger got off at stop 2).
        assertThat((List<String>) json(seatMap("S1", 3, 4, "GENERAL"), "$.seats[*].state"))
                .containsExactly("AVAILABLE", "AVAILABLE", "RAC_BERTH", "AVAILABLE");

        assertThat((List<String>) json(seatMap("S2", 0, 4, "GENERAL"), "$.seats[*].state"))
                .containsExactly("OTHER_QUOTA", "OTHER_QUOTA", "AVAILABLE", "AVAILABLE");
    }

    @Test
    void unknownJourneysAndCoachesAreExplained() throws Exception {
        MockHttpServletResponse noRun = send(get("/api/v1/availability").param("train", fx.trainNumber)
                .param("from", fx.stations.get(0)).param("to", fx.stations.get(4)).param("date", date.plusDays(1).toString()));
        assertThat(noRun.getStatus()).isEqualTo(404);
        assertThat((String) json(noRun, "$.code")).isEqualTo("JOURNEY_NOT_FOUND");

        assertThat(availability(4, 0, "GENERAL").getStatus()).as("backwards").isEqualTo(404);
        assertThat(seatMap("Z9", 0, 4, "GENERAL").getStatus()).isEqualTo(404);
        assertThat(send(get("/api/v1/runs/999999999/coaches").param("from", "A").param("to", "B")).getStatus()).isEqualTo(404);
        assertThat(availability(0, 4, "LADIES").getStatus()).isEqualTo(400);
    }

    @Test
    void availabilityIsPublic() throws Exception {
        assertThat(availability(0, 4, "GENERAL").getStatus()).isEqualTo(200);
        assertThat(seatMap("S1", 0, 4, "GENERAL").getStatus()).isEqualTo(200);
        assertThat(send(get("/api/v1/admin/runs")).getStatus()).isEqualTo(401);
    }

    @Test
    void runsAreGeneratedOncePerRunningDayForTrainsWithATimetableAndComposition() {
        long withoutComposition = trainWithRoute("EXPRESS", (short) 127);
        LocalDate from = date.plusDays(10);
        LocalDate to = from.plusDays(6);

        asAdmin(() -> runs.generate(from, to));
        int first = runsOf(fx.trainId, from, to);
        asAdmin(() -> runs.generate(from, to));

        assertThat(first).isEqualTo(7);
        assertThat(runsOf(fx.trainId, from, to)).as("repeating creates nothing new").isEqualTo(7);
        assertThat(runsOf(withoutComposition, from, to)).as("no composition, no runs").isZero();
        assertThat(jdbc.queryForObject("SELECT (booking_opens_at AT TIME ZONE 'Asia/Kolkata')::text FROM train_run WHERE train_id = ? AND origin_date = ?",
                String.class, fx.trainId, from)).isEqualTo(from.minusDays(60) + " 08:00:00");
    }

    @Test
    void standardCompositionsMakeImportedTrainsBookable() throws Exception {
        long express = trainWithRoute("EXPRESS", (short) 127);
        long passenger = trainWithRoute("PASSENGER", (short) 127);

        StandardCompositionService.Result result = asAdmin(() -> standard.createMissing(LocalDate.of(2020, 1, 1)));
        assertThat(result.created()).isPositive();

        List<Map<String, Object>> coaches = jdbc.queryForList("""
                SELECT cc.coach_code, count(*) FILTER (WHERE cs.quota = 'TATKAL') AS tatkal,
                       count(*) FILTER (WHERE cs.rac_berth) AS rac
                FROM composition c JOIN composition_coach cc ON cc.composition_id = c.id
                JOIN composition_seat cs ON cs.composition_coach_id = cc.id
                WHERE c.train_id = ? AND c.status = 'PUBLISHED'
                GROUP BY cc.coach_code, cc.position ORDER BY cc.position""", express);
        assertThat(coaches).extracting(r -> r.get("coach_code"))
                .containsExactly("A1", "B1", "B2", "B3", "B4", "S1", "S2", "S3", "S4", "S5", "S6", "S7", "S8");
        assertThat(coaches.get(4).get("tatkal")).isEqualTo(24L);  // B4: first third of the last 3A coach
        assertThat(coaches.get(12).get("tatkal")).isEqualTo(24L); // S8
        assertThat(coaches.get(5).get("rac")).isEqualTo(9L);      // S1 side lowers
        assertThat(coaches.get(0).get("rac")).isEqualTo(8L);      // A1 side lowers
        assertThat(jdbc.queryForObject("SELECT count(*) FROM composition WHERE train_id = ?", Integer.class, passenger)).isZero();

        asAdmin(() -> runs.generate(date, date));
        String number = jdbc.queryForObject("SELECT number FROM train WHERE id = ?", String.class, express);
        List<String> codes = jdbc.queryForList("""
                SELECT s.code FROM route_stop rs JOIN station s ON s.id = rs.station_id
                JOIN route_version v ON v.id = rs.route_version_id WHERE v.train_id = ? ORDER BY rs.seq""", String.class, express);
        MockHttpServletResponse response = send(get("/api/v1/availability").param("train", number)
                .param("from", codes.getFirst()).param("to", codes.getLast()).param("date", date.toString()));
        assertThat((List<String>) json(response, "$.classes[*].travelClass")).containsExactly("2A", "3A", "SL");
        // General confirmable seats: 2A 48 - 8 RAC; 3A 288 - 24 Tatkal - 9 RAC; SL 576 - 24 Tatkal - 9 RAC.
        assertThat((List<Integer>) json(response, "$.classes[*].capacity")).containsExactly(40, 255, 543);
    }

    // ---- helpers --------------------------------------------------------------------------

    private int available(int from, int to) throws Exception {
        return json(availability(from, to, "GENERAL"), "$.classes[0].available");
    }

    private MockHttpServletResponse availability(int from, int to, String quota) throws Exception {
        return send(get("/api/v1/availability").param("train", fx.trainNumber).param("from", fx.stations.get(from))
                .param("to", fx.stations.get(to)).param("date", date.toString()).param("quota", quota));
    }

    private MockHttpServletResponse seatMap(String coach, int from, int to, String quota) throws Exception {
        return send(get("/api/v1/runs/" + fx.runId + "/coaches/" + coach + "/seat-map")
                .param("from", fx.stations.get(from)).param("to", fx.stations.get(to)).param("quota", quota));
    }

    private void allocate(String seat, int from, int to, String kind, int slot, String status, String expiresIn) {
        jdbc.update("""
                INSERT INTO seat_allocation (run_id, composition_id, composition_seat_id, quota, rac_berth, slot,
                    from_seq, to_seq, kind, status, expires_at, created_at, updated_at)
                SELECT ?, ?, cs.id, cs.quota, cs.rac_berth, ?, ?, ?, ?, ?, clock_timestamp() + CAST(? AS interval), now(), now()
                FROM composition_seat cs WHERE cs.id = ?""",
                fx.runId, fx.compositionId, slot, from, to, kind, status, expiresIn, fx.seat(seat));
        // Written straight to the database, so no change event fires: obsolete the cached availability
        // the way a real committed change does.
        redis.opsForValue().increment("runver:" + fx.runId);
    }

    private long trainWithRoute(String category, short runningDays) {
        long train = jdbc.queryForObject("""
                INSERT INTO train (number, name, category, created_at, updated_at)
                VALUES (?, 'Standard Test', ?, now(), now()) RETURNING id""", Long.class,
                String.valueOf(NEXT_TRAIN.getAndIncrement()), category);
        long route = jdbc.queryForObject("""
                INSERT INTO route_version (train_id, version_no, status, running_days, effective_from, created_at, updated_at)
                VALUES (?, 1, 'PUBLISHED', ?, DATE '2020-01-01', now(), now()) RETURNING id""", Long.class, train, runningDays);
        for (int i = 0; i < 2; i++) {
            String code = UUID.randomUUID().toString().replace("-", "").substring(0, 7).toUpperCase();
            jdbc.update("INSERT INTO station (code, name, created_at, updated_at) VALUES (?, ?, now(), now())", code, "Std " + code);
            jdbc.update("""
                    INSERT INTO route_stop (route_version_id, seq, station_id, arrival_time, arrival_day,
                                            departure_time, departure_day, distance_km)
                    VALUES (?, ?, (SELECT id FROM station WHERE code = ?), ?::time, ?, ?::time, ?, ?)""",
                    route, i, code, i == 0 ? null : "12:00", i == 0 ? null : 0, i == 0 ? "06:00" : null, i == 0 ? 0 : null, i * 300);
        }
        return train;
    }

    private int runsOf(long train, LocalDate from, LocalDate to) {
        return jdbc.queryForObject("SELECT count(*) FROM train_run WHERE train_id = ? AND origin_date BETWEEN ? AND ?",
                Integer.class, train, from, to);
    }

    /** Service calls that write the audit trail need an authenticated (or system) context; none here. */
    private static <T> T asAdmin(java.util.function.Supplier<T> action) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("system", "n/a", "ROLE_ADMIN"));
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static <T> T json(MockHttpServletResponse response, String path) throws Exception {
        return JsonPath.read(response.getContentAsString(), path);
    }
}
