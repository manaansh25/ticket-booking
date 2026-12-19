package com.berthline.railway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.berthline.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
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

/** Timetable lifecycle through the admin API, against real PostgreSQL. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RouteAdminApiTests {

    private static final AtomicInteger NEXT_TRAIN = new AtomicInteger(30000);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private RequestPostProcessor admin;
    private String delhi;
    private String agra;
    private String bhopal;
    private long trainId;

    @BeforeEach
    void setUp() {
        long adminId = jdbc.queryForObject("""
                INSERT INTO app_user (email, password_hash, full_name, role, status, created_at, updated_at)
                VALUES (?, 'x', 'Test Admin', 'ADMIN', 'ACTIVE', now(), now()) RETURNING id""",
                Long.class, "admin-" + UUID.randomUUID() + "@example.test");
        admin = jwt().jwt(j -> j.subject(String.valueOf(adminId))).authorities(AuthorityUtils.createAuthorityList("ROLE_ADMIN"));
        delhi = station();
        agra = station();
        bhopal = station();
        trainId = jdbc.queryForObject("""
                INSERT INTO train (number, name, category, created_at, updated_at)
                VALUES (?, 'Test Express', 'EXPRESS', now(), now()) RETURNING id""",
                Long.class, String.valueOf(NEXT_TRAIN.getAndIncrement()));
    }

    @Test
    void draftThenPublishThenRetire() throws Exception {
        MockHttpServletResponse draft = createDraft("2026-01-01", null);
        assertThat(draft.getStatus()).isEqualTo(201);
        int id = json(draft, "$.id");
        assertThat((Integer) json(draft, "$.versionNo")).isEqualTo(1);
        assertThat((String) json(draft, "$.status")).isEqualTo("DRAFT");
        assertThat((List<?>) json(draft, "$.issues")).isNotEmpty(); // no stops yet

        MockHttpServletResponse saved = saveStops(id, 0, validStops());
        assertThat(saved.getStatus()).isEqualTo(200);
        assertThat((List<?>) json(saved, "$.issues")).isEmpty();
        assertThat((List<String>) json(saved, "$.stops[*].stationCode")).containsExactly(delhi, agra, bhopal);
        assertThat((Integer) json(saved, "$.stops[2].arrivalDay")).isEqualTo(1);

        MockHttpServletResponse published = send(post("/api/v1/admin/routes/" + id + "/publish").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + (Integer) json(saved, "$.version") + "}"));
        assertThat(published.getStatus()).isEqualTo(200);
        assertThat((String) json(published, "$.status")).isEqualTo("PUBLISHED");

        // A published timetable is frozen.
        assertThat(saveStops(id, json(published, "$.version"), validStops()).getStatus()).isEqualTo(409);
        assertThat(send(delete("/api/v1/admin/routes/" + id).with(admin)).getStatus()).isEqualTo(409);

        MockHttpServletResponse retired = send(post("/api/v1/admin/routes/" + id + "/retire").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + (Integer) json(published, "$.version") + "}"));
        assertThat((String) json(retired, "$.status")).isEqualTo("RETIRED");

        List<String> actions = jdbc.queryForList(
                "SELECT action FROM audit_log WHERE entity_type = 'ROUTE' AND entity_id = ? ORDER BY id",
                String.class, String.valueOf(id));
        assertThat(actions).containsExactly("ROUTE_CREATED", "ROUTE_UPDATED", "ROUTE_PUBLISHED", "ROUTE_RETIRED");
    }

    @Test
    void anInvalidDraftCanBeSavedButNotPublished() throws Exception {
        int id = json(createDraft("2026-01-01", null), "$.id");
        String backwards = """
                [{"stationCode":"%s","departureTime":"22:00","departureDay":0,"distanceKm":0},
                 {"stationCode":"%s","arrivalTime":"00:10","arrivalDay":0,"departureTime":"00:15","departureDay":0,"distanceKm":195},
                 {"stationCode":"%s","arrivalTime":"07:10","arrivalDay":1,"distanceKm":702}]""".formatted(delhi, agra, bhopal);

        MockHttpServletResponse saved = saveStops(id, 0, backwards);
        assertThat(saved.getStatus()).isEqualTo(200);
        assertThat((List<String>) json(saved, "$.issues")).singleElement().asString().contains("arrives before");

        MockHttpServletResponse refused = send(post("/api/v1/admin/routes/" + id + "/publish").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":1}"));
        assertThat(refused.getStatus()).isEqualTo(400);
        assertThat((String) json(refused, "$.code")).isEqualTo("ROUTE_INVALID");
        assertThat((List<?>) json(refused, "$.issues")).hasSize(1);
    }

    @Test
    void unknownStationCodesAreNamed() throws Exception {
        int id = json(createDraft("2026-01-01", null), "$.id");
        String stops = """
                [{"stationCode":"%s","departureTime":"10:00","departureDay":0,"distanceKm":0},
                 {"stationCode":"NOSUCH1","arrivalTime":"12:00","arrivalDay":0,"distanceKm":100}]""".formatted(delhi);

        MockHttpServletResponse response = saveStops(id, 0, stops);

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat((String) json(response, "$.code")).isEqualTo("UNKNOWN_STATION");
        assertThat((List<String>) json(response, "$.stationCodes")).containsExactly("NOSUCH1");
    }

    @Test
    void overlappingPublishedTimetablesAreRefused() throws Exception {
        publishValid("2026-01-01", "2026-06-30");

        int second = json(createDraft("2026-06-01", null), "$.id");
        saveStops(second, 0, validStops());
        MockHttpServletResponse refused = send(post("/api/v1/admin/routes/" + second + "/publish").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":1}"));

        assertThat(refused.getStatus()).isEqualTo(409);
        assertThat((String) json(refused, "$.code")).isEqualTo("ROUTE_OVERLAPS_PUBLISHED");
    }

    @Test
    void aCopiedDraftStartsWithTheSameStops() throws Exception {
        int original = publishValid("2026-01-01", "2026-06-30");

        MockHttpServletResponse copy = send(post("/api/v1/admin/trains/" + trainId + "/routes").with(admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"runningDays\":[\"MONDAY\",\"FRIDAY\"],\"effectiveFrom\":\"2026-07-01\",\"copyFromRouteId\":" + original + "}"));

        assertThat(copy.getStatus()).isEqualTo(201);
        assertThat((Integer) json(copy, "$.versionNo")).isEqualTo(2);
        assertThat((List<String>) json(copy, "$.stops[*].stationCode")).containsExactly(delhi, agra, bhopal);
        assertThat((List<String>) json(copy, "$.runningDays")).containsExactly("MONDAY", "FRIDAY");
        assertThat((List<?>) json(copy, "$.issues")).isEmpty();
    }

    @Test
    void anInactiveStationBlocksPublishing() throws Exception {
        int id = json(createDraft("2026-01-01", null), "$.id");
        saveStops(id, 0, validStops());
        jdbc.update("UPDATE station SET active = false WHERE code = ?", agra);

        MockHttpServletResponse view = send(get("/api/v1/admin/routes/" + id).with(admin));

        assertThat((List<String>) json(view, "$.issues")).containsExactly("Station " + agra + " is inactive.");
    }

    @Test
    void simultaneousDraftsGetDistinctVersionNumbers() throws Exception {
        List<Integer> numbers = inParallel(6, () -> json(createDraft("2026-01-01", null), "$.versionNo"));

        assertThat(numbers).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6);
    }

    @Test
    void ordinaryUsersCannotSeeTimetableAdministration() throws Exception {
        RequestPostProcessor user = jwt().authorities(AuthorityUtils.createAuthorityList("ROLE_USER"));
        assertThat(send(get("/api/v1/admin/trains/" + trainId + "/routes").with(user)).getStatus()).isEqualTo(403);
    }

    // ---- helpers --------------------------------------------------------------------------

    private int publishValid(String from, String to) throws Exception {
        int id = json(createDraft(from, to), "$.id");
        saveStops(id, 0, validStops());
        MockHttpServletResponse published = send(post("/api/v1/admin/routes/" + id + "/publish").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":1}"));
        assertThat(published.getStatus()).isEqualTo(200);
        return id;
    }

    private String validStops() {
        return """
                [{"stationCode":"%s","departureTime":"22:00","departureDay":0,"distanceKm":0},
                 {"stationCode":"%s","arrivalTime":"23:58","arrivalDay":0,"departureTime":"00:03","departureDay":1,"distanceKm":195},
                 {"stationCode":"%s","arrivalTime":"07:10","arrivalDay":1,"distanceKm":702}]""".formatted(delhi, agra, bhopal);
    }

    private MockHttpServletResponse createDraft(String from, String to) throws Exception {
        String body = "{\"runningDays\":[\"MONDAY\",\"WEDNESDAY\",\"FRIDAY\"],\"effectiveFrom\":\"" + from + "\""
                + (to == null ? "" : ",\"effectiveTo\":\"" + to + "\"") + "}";
        return send(post("/api/v1/admin/trains/" + trainId + "/routes").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private MockHttpServletResponse saveStops(int routeId, int version, String stops) throws Exception {
        String body = "{\"runningDays\":[\"MONDAY\",\"WEDNESDAY\",\"FRIDAY\"],\"effectiveFrom\":\"2026-01-01\","
                + "\"stops\":" + stops + ",\"version\":" + version + "}";
        return send(put("/api/v1/admin/routes/" + routeId).with(admin).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String station() {
        String code = UUID.randomUUID().toString().replace("-", "").substring(0, 7).toUpperCase();
        jdbc.update("INSERT INTO station (code, name, created_at, updated_at) VALUES (?, ?, now(), now())", code, "Station " + code);
        return code;
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static <T> T json(MockHttpServletResponse response, String path) throws Exception {
        return JsonPath.read(response.getContentAsString(), path);
    }

    private static <T> List<T> inParallel(int threads, Callable<T> task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }
}
