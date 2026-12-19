package com.berthline.railway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.berthline.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Public search against real PostgreSQL. Each test builds its own stations and a Monday-only
 * overnight train: A 22:00 -> B 23:58/00:03 -> C 02:00/02:05 -> D 07:10 (next day).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class TrainSearchApiTests {

    private static final AtomicInteger NEXT_TRAIN = new AtomicInteger(40000);
    private static final short MONDAY_ONLY = 1;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private String a;
    private String b;
    private String c;
    private String d;
    private String prefix;
    private String trainNumber;
    private long routeId;
    private LocalDate nextMonday;

    @BeforeEach
    void buildNetwork() {
        prefix = "Zq" + UUID.randomUUID().toString().substring(0, 6);
        a = station(prefix + " Alpha");
        b = station(prefix + " Bravo");
        c = station(prefix + " Charlie");
        d = station(prefix + " Delta");
        trainNumber = String.valueOf(NEXT_TRAIN.getAndIncrement());
        long trainId = jdbc.queryForObject("""
                INSERT INTO train (number, name, category, created_at, updated_at)
                VALUES (?, 'Night Mail', 'MAIL_EXPRESS', now(), now()) RETURNING id""", Long.class, trainNumber);
        routeId = jdbc.queryForObject("""
                INSERT INTO route_version (train_id, version_no, status, running_days, effective_from, created_at, updated_at)
                VALUES (?, 1, 'PUBLISHED', ?, DATE '2020-01-01', now(), now()) RETURNING id""",
                Long.class, trainId, MONDAY_ONLY);
        stop(0, a, null, null, "22:00", 0, 0);
        stop(1, b, "23:58", 0, "00:03", 1, 195);
        stop(2, c, "02:00", 1, "02:05", 1, 313);
        stop(3, d, "07:10", 1, null, null, 702);
        nextMonday = LocalDate.now(ZoneId.of("Asia/Kolkata")).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
    }

    @Test
    void findsTheTrainOnItsRunningDayWithTimesDurationAndDistance() throws Exception {
        MockHttpServletResponse response = search(a, d, nextMonday);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat((List<String>) json(response, "$.trains[*].trainNumber")).containsExactly(trainNumber);
        assertThat((String) json(response, "$.trains[0].departure")).isEqualTo(nextMonday + "T22:00:00");
        assertThat((String) json(response, "$.trains[0].arrival")).isEqualTo(nextMonday.plusDays(1) + "T07:10:00");
        assertThat((Integer) json(response, "$.trains[0].durationMinutes")).isEqualTo(9 * 60 + 10);
        assertThat((Integer) json(response, "$.trains[0].distanceKm")).isEqualTo(702);
        assertThat((String) json(response, "$.from.code")).isEqualTo(a);

        assertThat(trainsOn(a, d, nextMonday.plusDays(1))).isEmpty(); // does not run on Tuesday
    }

    @Test
    void aStationReachedAfterMidnightIsSearchedByItsOwnDate() throws Exception {
        // C is reached at 02:00 on Tuesday by the train that left A on Monday.
        MockHttpServletResponse tuesday = search(c, d, nextMonday.plusDays(1));

        assertThat((List<String>) json(tuesday, "$.trains[*].trainNumber")).containsExactly(trainNumber);
        assertThat((String) json(tuesday, "$.trains[0].trainStartDate")).isEqualTo(nextMonday.toString());
        assertThat((String) json(tuesday, "$.trains[0].departure")).isEqualTo(nextMonday.plusDays(1) + "T02:05:00");
        assertThat(trainsOn(c, d, nextMonday)).isEmpty();
    }

    @Test
    void theHaltThatCrossesMidnightUsesItsDepartureDay() throws Exception {
        // B is reached at 23:58 Monday but left at 00:03 Tuesday: the journey date is Tuesday.
        assertThat(trainsOn(b, d, nextMonday.plusDays(1))).containsExactly(trainNumber);
        assertThat(trainsOn(b, d, nextMonday)).isEmpty();
    }

    @Test
    void onlyForwardJourneysOnPublishedTimetablesOfActiveTrainsAreFound() throws Exception {
        assertThat(trainsOn(d, a, nextMonday)).as("wrong direction").isEmpty();

        jdbc.update("UPDATE route_version SET status = 'RETIRED' WHERE id = ?", routeId);
        assertThat(trainsOn(a, d, nextMonday)).as("retired timetable").isEmpty();

        jdbc.update("UPDATE route_version SET status = 'PUBLISHED' WHERE id = ?", routeId);
        jdbc.update("UPDATE train SET active = false WHERE number = ?", trainNumber);
        assertThat(trainsOn(a, d, nextMonday)).as("inactive train").isEmpty();
    }

    @Test
    void validityDatesAreRespected() throws Exception {
        jdbc.update("UPDATE route_version SET effective_from = ? WHERE id = ?", nextMonday.plusDays(7), routeId);

        assertThat(trainsOn(a, d, nextMonday)).isEmpty();
        assertThat(trainsOn(a, d, nextMonday.plusDays(7))).containsExactly(trainNumber);
    }

    @Test
    void stopsClosedToBoardingAreNotOffered() throws Exception {
        jdbc.update("UPDATE route_stop SET boarding_allowed = false WHERE route_version_id = ? AND seq = 0", routeId);

        assertThat(trainsOn(a, d, nextMonday)).isEmpty();
    }

    @Test
    void filtersAndSorting() throws Exception {
        assertThat(json(send(get("/api/v1/search/trains").param("from", a).param("to", d)
                .param("date", nextMonday.toString()).param("categories", "RAJDHANI")), "$.trains").toString())
                .isEqualTo("[]");
        assertThat(json(send(get("/api/v1/search/trains").param("from", a).param("to", d)
                .param("date", nextMonday.toString()).param("departAfter", "22:30")), "$.trains").toString())
                .isEqualTo("[]");
        assertThat((List<String>) json(send(get("/api/v1/search/trains").param("from", a.toLowerCase()).param("to", d)
                .param("date", nextMonday.toString()).param("sort", "DURATION").param("categories", "MAIL_EXPRESS")),
                "$.trains[*].trainNumber")).containsExactly(trainNumber);
    }

    @Test
    void badSearchesAreExplained() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        assertThat((String) json(search(a, a, nextMonday), "$.code")).isEqualTo("SEARCH_INVALID");
        assertThat((String) json(search(a, d, today.minusDays(1)), "$.code")).isEqualTo("SEARCH_INVALID");
        assertThat((String) json(search(a, d, today.plusDays(61)), "$.code")).isEqualTo("SEARCH_INVALID");

        MockHttpServletResponse unknown = search(a, "NOPE99", nextMonday);
        assertThat(unknown.getStatus()).isEqualTo(400);
        assertThat((List<String>) json(unknown, "$.stationCodes")).containsExactly("NOPE99");
        assertThat(send(get("/api/v1/search/trains").param("from", a)).getStatus()).isEqualTo(400);
    }

    @Test
    void autocompleteFindsServedStationsWithTheBestMatchFirst() throws Exception {
        String unserved = station(prefix + " Echo"); // no train stops here

        MockHttpServletResponse byName = send(get("/api/v1/stations").param("query", prefix.toLowerCase()));
        assertThat((List<String>) json(byName, "$[*].code")).containsExactlyInAnyOrder(a, b, c, d).doesNotContain(unserved);

        MockHttpServletResponse byCode = send(get("/api/v1/stations").param("query", c.toLowerCase()));
        assertThat((String) json(byCode, "$[0].code")).isEqualTo(c);

        assertThat(send(get("/api/v1/stations").param("query", "%")).getStatus()).isEqualTo(400); // too short
        assertThat(json(send(get("/api/v1/stations").param("query", "%%")), "$").toString()).isEqualTo("[]");
    }

    @Test
    void trainDetailsShowTheTimetableInForce() throws Exception {
        MockHttpServletResponse details = send(get("/api/v1/trains/" + trainNumber).param("date", nextMonday.toString()));

        assertThat(details.getStatus()).isEqualTo(200);
        assertThat((String) json(details, "$.name")).isEqualTo("Night Mail");
        assertThat((List<String>) json(details, "$.timetable.stops[*].stationCode")).containsExactly(a, b, c, d);
        assertThat((List<String>) json(details, "$.timetable.runningDays")).containsExactly("MONDAY");
        assertThat((Boolean) json(details, "$.timetable.distancesEstimated")).isFalse();

        assertThat(send(get("/api/v1/trains/99999")).getStatus()).isEqualTo(404);
    }

    @Test
    void searchIsPublic() throws Exception {
        assertThat(search(a, d, nextMonday).getStatus()).isEqualTo(200);
        assertThat(send(get("/api/v1/trains/" + trainNumber)).getStatus()).isEqualTo(200);
        assertThat(send(get("/api/v1/admin/trains")).getStatus()).as("admin stays protected").isEqualTo(401);
    }

    // ---- helpers --------------------------------------------------------------------------

    private List<String> trainsOn(String from, String to, LocalDate date) throws Exception {
        MockHttpServletResponse response = search(from, to, date);
        assertThat(response.getStatus()).isEqualTo(200);
        return json(response, "$.trains[*].trainNumber");
    }

    private MockHttpServletResponse search(String from, String to, LocalDate date) throws Exception {
        return send(get("/api/v1/search/trains").param("from", from).param("to", to).param("date", date.toString()));
    }

    private String station(String name) {
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 7).toUpperCase();
        jdbc.update("INSERT INTO station (code, name, created_at, updated_at) VALUES (?, ?, now(), now())", code, name);
        return code;
    }

    private void stop(int seq, String code, String arrival, Integer arrivalDay, String departure, Integer departureDay, int km) {
        jdbc.update("""
                INSERT INTO route_stop (route_version_id, seq, station_id, arrival_time, arrival_day,
                                        departure_time, departure_day, distance_km)
                VALUES (?, ?, (SELECT id FROM station WHERE code = ?), ?::time, ?, ?::time, ?, ?)""",
                routeId, seq, code, arrival, arrivalDay, departure, departureDay, km);
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static <T> T json(MockHttpServletResponse response, String path) throws Exception {
        return JsonPath.read(response.getContentAsString(), path);
    }
}
