package com.berthline.railway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.berthline.TestcontainersConfiguration;
import com.berthline.railway.api.StationAdminController;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * The admin station and train API against real PostgreSQL. Not transactional on purpose: each
 * request commits, as in production, so concurrency and rollback behaviour are the real thing.
 * Every test uses its own random codes, so tests do not interfere.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RailwayAdminApiTests {

    private static final AtomicInteger NEXT_TRAIN = new AtomicInteger(20000);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    StationAdminController stationController;

    private long adminId;
    private RequestPostProcessor admin;
    private RequestPostProcessor ordinaryUser;

    @BeforeEach
    void createAdminAccount() {
        adminId = jdbc.queryForObject("""
                INSERT INTO app_user (email, password_hash, full_name, role, status, created_at, updated_at)
                VALUES (?, 'not-a-real-hash', 'Test Admin', 'ADMIN', 'ACTIVE', now(), now()) RETURNING id""",
                Long.class, "admin-" + UUID.randomUUID() + "@example.test");
        admin = jwt().jwt(j -> j.subject(String.valueOf(adminId))).authorities(AuthorityUtils.createAuthorityList("ROLE_ADMIN"));
        ordinaryUser = jwt().jwt(j -> j.subject("1")).authorities(AuthorityUtils.createAuthorityList("ROLE_USER"));
    }

    // ---- who may use it -------------------------------------------------------------------

    @Test
    void onlyAdministratorsMayUseTheAdminEndpoints() throws Exception {
        assertThat(send(get("/api/v1/admin/stations")).getStatus()).isEqualTo(401);
        assertThat(send(get("/api/v1/admin/stations").with(ordinaryUser)).getStatus()).isEqualTo(403);
        assertThat(send(get("/api/v1/admin/trains").with(ordinaryUser)).getStatus()).isEqualTo(403);
        assertThat(send(get("/api/v1/admin/audit-logs").with(ordinaryUser)).getStatus()).isEqualTo(403);
        assertThat(send(get("/api/v1/admin/stations").with(admin)).getStatus()).isEqualTo(200);
    }

    @Test
    void theRoleCheckAlsoHoldsWithoutTheUrlRule() {
        // Calls the controller directly, skipping the filter chain: method security must still refuse.
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("someone", "n/a", "ROLE_USER"));
        try {
            assertThatThrownBy(() -> stationController.list(null, null, 0, 20))
                    .isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    // ---- stations -------------------------------------------------------------------------

    @Test
    void createReadUpdateAndDeleteAStation() throws Exception {
        String code = uniqueCode();
        MockHttpServletResponse created = send(post("/api/v1/admin/stations").with(admin).contentType(MediaType.APPLICATION_JSON)
                .content(stationJson(code.toLowerCase(), "New Delhi", "Delhi", "28.6428", "77.2197")));

        assertThat(created.getStatus()).isEqualTo(201);
        assertThat((String) json(created, "$.code")).isEqualTo(code); // normalised to upper case
        assertThat((Integer) json(created, "$.version")).isZero();
        int id = json(created, "$.id");
        assertThat(created.getHeader("Location")).endsWith("/api/v1/admin/stations/" + id);

        MockHttpServletResponse changed = send(put("/api/v1/admin/stations/" + id).with(admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"New Delhi Junction\",\"state\":\"Delhi\",\"latitude\":28.6428,\"longitude\":77.2197,\"active\":true,\"version\":0}"));
        assertThat(changed.getStatus()).isEqualTo(200);
        assertThat((String) json(changed, "$.name")).isEqualTo("New Delhi Junction");
        assertThat((String) json(changed, "$.code")).isEqualTo(code); // the code never changes
        assertThat((Integer) json(changed, "$.version")).isEqualTo(1);

        assertThat(send(delete("/api/v1/admin/stations/" + id).with(admin)).getStatus()).isEqualTo(204);
        assertThat(send(get("/api/v1/admin/stations/" + id).with(admin)).getStatus()).isEqualTo(404);
    }

    @Test
    void aDuplicateStationCodeIsRefusedIgnoringCase() throws Exception {
        String code = uniqueCode();
        createStation(code);

        MockHttpServletResponse again = send(post("/api/v1/admin/stations").with(admin).contentType(MediaType.APPLICATION_JSON)
                .content(stationJson(code.toLowerCase(), "Another", null, null, null)));

        assertThat(again.getStatus()).isEqualTo(409);
        assertThat((String) json(again, "$.code")).isEqualTo("STATION_CODE_TAKEN");
    }

    @Test
    void invalidStationInputListsTheFields() throws Exception {
        MockHttpServletResponse response = send(post("/api/v1/admin/stations").with(admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"X\",\"name\":\"\",\"latitude\":120}"));

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat((String) json(response, "$.code")).isEqualTo("VALIDATION_FAILED");
        List<String> fields = JsonPath.read(response.getContentAsString(), "$.errors[*].field");
        assertThat(fields).contains("code", "name", "latitude");
    }

    @Test
    void latitudeWithoutLongitudeIsRefused() throws Exception {
        MockHttpServletResponse response = send(post("/api/v1/admin/stations").with(admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content(stationJson(uniqueCode(), "Half Located", null, "20.5", null)));

        assertThat(response.getStatus()).isEqualTo(400);
    }

    @Test
    void editingWithAStaleVersionIsRefused() throws Exception {
        int id = createStation(uniqueCode());
        String body = "{\"name\":\"Renamed\",\"active\":true,\"version\":0}";
        assertThat(send(put("/api/v1/admin/stations/" + id).with(admin).contentType(MediaType.APPLICATION_JSON).content(body))
                .getStatus()).isEqualTo(200);

        // A second admin still holds version 0.
        MockHttpServletResponse stale = send(put("/api/v1/admin/stations/" + id).with(admin)
                .contentType(MediaType.APPLICATION_JSON).content(body.replace("Renamed", "Overwrite")));

        assertThat(stale.getStatus()).isEqualTo(409);
        MockHttpServletResponse current = send(get("/api/v1/admin/stations/" + id).with(admin));
        assertThat((String) json(current, "$.name")).isEqualTo("Renamed");
    }

    @Test
    void searchFiltersPagesAndTreatsWildcardsAsPlainText() throws Exception {
        String marker = "QZ" + UUID.randomUUID().toString().replace("-", "").substring(0, 5).toUpperCase();
        for (int i = 1; i <= 3; i++) {
            createStation(marker + i);
        }
        createStation(uniqueCode());

        MockHttpServletResponse firstPage = send(get("/api/v1/admin/stations").with(admin)
                .param("query", marker.toLowerCase()).param("size", "2"));
        assertThat((Integer) json(firstPage, "$.totalElements")).isEqualTo(3);
        assertThat((Integer) json(firstPage, "$.totalPages")).isEqualTo(2);
        assertThat((List<?>) json(firstPage, "$.content")).hasSize(2);

        MockHttpServletResponse wildcard = send(get("/api/v1/admin/stations").with(admin).param("query", "%"));
        assertThat((Integer) json(wildcard, "$.totalElements")).isZero();
    }

    @Test
    void pageSizeIsCapped() throws Exception {
        assertThat(send(get("/api/v1/admin/stations").with(admin).param("size", "1000")).getStatus()).isEqualTo(400);
    }

    @Test
    void aStationUsedByARouteCannotBeDeletedAndLeavesNoAuditTrace() throws Exception {
        int stationId = createStation(uniqueCode());
        long versionId = routeVersion(createTrain());
        jdbc.update("""
                INSERT INTO route_stop (route_version_id, seq, station_id, departure_time, departure_day, distance_km)
                VALUES (?, 0, ?, '10:00', 0, 0)""", versionId, stationId);
        int auditRowsBefore = auditRows("STATION", stationId);

        MockHttpServletResponse response = send(delete("/api/v1/admin/stations/" + stationId).with(admin));

        assertThat(response.getStatus()).isEqualTo(409);
        assertThat((String) json(response, "$.code")).isEqualTo("STATION_IN_USE");
        assertThat(send(get("/api/v1/admin/stations/" + stationId).with(admin)).getStatus()).isEqualTo(200);
        assertThat(auditRows("STATION", stationId)).isEqualTo(auditRowsBefore); // the failed delete was rolled back with its audit row
    }

    @Test
    void simultaneousCreatesOfOneStationCodeProduceOne() throws Exception {
        String code = uniqueCode();

        List<Integer> statuses = inParallel(8, () -> send(post("/api/v1/admin/stations").with(admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content(stationJson(code, "Race", null, null, null))).getStatus());

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(7);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM station WHERE code = ?", Integer.class, code)).isEqualTo(1);
    }

    // ---- trains ---------------------------------------------------------------------------

    @Test
    void createUpdateAndDeleteATrain() throws Exception {
        String number = nextTrainNumber();
        MockHttpServletResponse created = send(post("/api/v1/admin/trains").with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"number\":\"" + number + "\",\"name\":\"Test Mail\",\"category\":\"MAIL_EXPRESS\"}"));
        assertThat(created.getStatus()).isEqualTo(201);
        int id = json(created, "$.id");

        MockHttpServletResponse changed = send(put("/api/v1/admin/trains/" + id).with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Test Superfast\",\"category\":\"SUPERFAST\",\"active\":false,\"version\":0}"));
        assertThat(changed.getStatus()).isEqualTo(200);
        assertThat((String) json(changed, "$.category")).isEqualTo("SUPERFAST");
        assertThat((Boolean) json(changed, "$.active")).isFalse();
        assertThat((String) json(changed, "$.number")).isEqualTo(number);

        assertThat(send(delete("/api/v1/admin/trains/" + id).with(admin)).getStatus()).isEqualTo(204);
    }

    @Test
    void trainInputIsValidated() throws Exception {
        assertThat(send(post("/api/v1/admin/trains").with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"number\":\"12\",\"name\":\"Bad\",\"category\":\"EXPRESS\"}")).getStatus()).isEqualTo(400);
        assertThat(send(post("/api/v1/admin/trains").with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"number\":\"" + nextTrainNumber() + "\",\"name\":\"Bad\",\"category\":\"HYPERLOOP\"}")).getStatus())
                .isEqualTo(400);
    }

    @Test
    void aDuplicateTrainNumberIsRefused() throws Exception {
        String number = nextTrainNumber();
        String body = "{\"number\":\"" + number + "\",\"name\":\"Dup\",\"category\":\"EXPRESS\"}";
        send(post("/api/v1/admin/trains").with(admin).contentType(MediaType.APPLICATION_JSON).content(body));

        MockHttpServletResponse again = send(post("/api/v1/admin/trains").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content(body));

        assertThat(again.getStatus()).isEqualTo(409);
        assertThat((String) json(again, "$.code")).isEqualTo("TRAIN_NUMBER_TAKEN");
    }

    @Test
    void aTrainWithRouteVersionsCannotBeDeleted() throws Exception {
        int trainId = createTrain();
        routeVersion(trainId);

        MockHttpServletResponse response = send(delete("/api/v1/admin/trains/" + trainId).with(admin));

        assertThat(response.getStatus()).isEqualTo(409);
        assertThat((String) json(response, "$.code")).isEqualTo("TRAIN_IN_USE");
    }

    // ---- audit trail ----------------------------------------------------------------------

    @Test
    void everyChangeIsRecordedWithWhoAndBeforeAndAfter() throws Exception {
        int id = createStation(uniqueCode());
        send(put("/api/v1/admin/stations/" + id).with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Renamed Station\",\"active\":false,\"version\":0}"));
        send(delete("/api/v1/admin/stations/" + id).with(admin));

        MockHttpServletResponse log = send(get("/api/v1/admin/audit-logs").with(admin)
                .param("entityType", "STATION").param("entityId", String.valueOf(id)));

        assertThat((Integer) json(log, "$.totalElements")).isEqualTo(3);
        // Newest first: delete, update, create.
        assertThat((List<String>) json(log, "$.content[*].action"))
                .containsExactly("STATION_DELETED", "STATION_UPDATED", "STATION_CREATED");
        assertThat((Integer) json(log, "$.content[1].actorId")).isEqualTo((int) adminId);
        assertThat((String) json(log, "$.content[1].before.name")).startsWith("Station ");
        assertThat((String) json(log, "$.content[1].after.name")).isEqualTo("Renamed Station");
        assertThat((Boolean) json(log, "$.content[1].after.active")).isFalse();
        assertThat((Object) json(log, "$.content[2].before")).isNull();   // creation has no "before"
        assertThat((Object) json(log, "$.content[0].after")).isNull();    // deletion has no "after"
        assertThat((String) json(log, "$.content[0].requestId")).isNotBlank();
    }

    @Test
    void theAuditTrailCannotBeEditedOrDeleted() throws Exception {
        createStation(uniqueCode());

        assertThatThrownBy(() -> jdbc.update("UPDATE audit_log SET action = 'FORGED'"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_log"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE audit_log"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---- helpers --------------------------------------------------------------------------

    private int createStation(String code) throws Exception {
        MockHttpServletResponse response = send(post("/api/v1/admin/stations").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content(stationJson(code, "Station " + code, null, null, null)));
        assertThat(response.getStatus()).isEqualTo(201);
        return json(response, "$.id");
    }

    private int createTrain() throws Exception {
        MockHttpServletResponse response = send(post("/api/v1/admin/trains").with(admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"number\":\"" + nextTrainNumber() + "\",\"name\":\"Test Train\",\"category\":\"EXPRESS\"}"));
        assertThat(response.getStatus()).isEqualTo(201);
        return json(response, "$.id");
    }

    private long routeVersion(long trainId) {
        return jdbc.queryForObject("""
                INSERT INTO route_version (train_id, version_no, status, running_days, effective_from, created_at, updated_at)
                VALUES (?, 1, 'DRAFT', 127, DATE '2026-01-01', now(), now()) RETURNING id""", Long.class, trainId);
    }

    private int auditRows(String entityType, long entityId) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE entity_type = ? AND entity_id = ?",
                Integer.class, entityType, String.valueOf(entityId));
    }

    private static String stationJson(String code, String name, String state, String lat, String lng) {
        return "{\"code\":\"%s\",\"name\":\"%s\"%s%s%s}".formatted(code, name,
                state == null ? "" : ",\"state\":\"" + state + "\"",
                lat == null ? "" : ",\"latitude\":" + lat,
                lng == null ? "" : ",\"longitude\":" + lng);
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static <T> T json(MockHttpServletResponse response, String path) throws Exception {
        return JsonPath.read(response.getContentAsString(), path);
    }

    private static String uniqueCode() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 7).toUpperCase();
    }

    private static String nextTrainNumber() {
        return String.valueOf(NEXT_TRAIN.getAndIncrement());
    }

    /** Releases all threads at the same moment to provoke a real race. */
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
