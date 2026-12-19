package com.berthline.fleet;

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

/** Layouts and compositions through the admin API, against real PostgreSQL. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class FleetAdminApiTests {

    private static final AtomicInteger NEXT_TRAIN = new AtomicInteger(60000);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private RequestPostProcessor admin;
    private long trainId;

    @BeforeEach
    void setUp() {
        long adminId = jdbc.queryForObject("""
                INSERT INTO app_user (email, password_hash, full_name, role, status, created_at, updated_at)
                VALUES (?, 'x', 'Test Admin', 'ADMIN', 'ACTIVE', now(), now()) RETURNING id""",
                Long.class, "admin-" + UUID.randomUUID() + "@example.test");
        admin = jwt().jwt(j -> j.subject(String.valueOf(adminId))).authorities(AuthorityUtils.createAuthorityList("ROLE_ADMIN"));
        trainId = jdbc.queryForObject("""
                INSERT INTO train (number, name, category, created_at, updated_at)
                VALUES (?, 'Test Express', 'EXPRESS', now(), now()) RETURNING id""",
                Long.class, String.valueOf(NEXT_TRAIN.getAndIncrement()));
    }

    // ---- layouts --------------------------------------------------------------------------

    @Test
    void templatesAreListed() throws Exception {
        MockHttpServletResponse response = send(get("/api/v1/admin/layout-templates").with(admin));

        assertThat((List<String>) json(response, "$[*].code"))
                .containsExactly("SL_72", "AC3_72", "AC2_48", "AC1_24", "CC_75", "EC_56");
        assertThat((List<String>) json(response, "$[*].travelClass")).containsExactly("SL", "3A", "2A", "1A", "CC", "EC");
    }

    @Test
    void aLayoutFromATemplateCanBeActivatedAndIsThenFrozen() throws Exception {
        MockHttpServletResponse created = createLayout("AC3_72");
        assertThat(created.getStatus()).isEqualTo(201);
        assertThat((String) json(created, "$.travelClass")).isEqualTo("3A");
        assertThat((Integer) json(created, "$.seatCount")).isEqualTo(72);
        assertThat((List<?>) json(created, "$.issues")).isEmpty();
        int id = json(created, "$.id");

        MockHttpServletResponse active = send(post("/api/v1/admin/layouts/" + id + "/activate").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"));
        assertThat((String) json(active, "$.status")).isEqualTo("ACTIVE");

        MockHttpServletResponse edit = send(put("/api/v1/admin/layouts/" + id).with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"x\",\"gridRows\":1,\"gridCols\":1,\"seats\":[],\"version\":1}"));
        assertThat(edit.getStatus()).isEqualTo(409);
        assertThat((String) json(edit, "$.code")).isEqualTo("LAYOUT_NOT_EDITABLE");
    }

    @Test
    void anInvalidCustomLayoutCanBeSavedButNotActivated() throws Exception {
        int id = json(send(post("/api/v1/admin/layouts").with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + uniqueCode() + "\",\"name\":\"Custom\",\"travelClass\":\"CC\",\"gridRows\":3,\"gridCols\":2}")),
                "$.id");
        String seats = """
                [{"seatNo":1,"berthType":"WS","gridRow":0,"gridCol":0},
                 {"seatNo":2,"berthType":"LB","gridRow":1,"gridCol":0}]""";

        MockHttpServletResponse saved = send(put("/api/v1/admin/layouts/" + id).with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Custom\",\"gridRows\":3,\"gridCols\":2,\"seats\":" + seats + ",\"version\":0}"));
        assertThat(saved.getStatus()).isEqualTo(200);
        assertThat((List<String>) json(saved, "$.issues")).containsExactly("Seat 2: lower is not a berth type of AC Chair Car.");

        MockHttpServletResponse refused = send(post("/api/v1/admin/layouts/" + id + "/activate").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":1}"));
        assertThat(refused.getStatus()).isEqualTo(400);
        assertThat((String) json(refused, "$.code")).isEqualTo("LAYOUT_INVALID");
    }

    @Test
    void layoutsAreFilteredByClassCode() throws Exception {
        createLayout("EC_56");

        MockHttpServletResponse ec = send(get("/api/v1/admin/layouts").with(admin).param("travelClass", "EC"));

        assertThat(ec.getStatus()).isEqualTo(200);
        assertThat((List<String>) json(ec, "$[*].travelClass")).isNotEmpty().containsOnly("EC");
    }

    // ---- compositions ---------------------------------------------------------------------

    @Test
    void buildAssignQuotasPublishAndFreeze() throws Exception {
        long sleeper = activeLayout("SL_72");
        long ac3 = activeLayout("AC3_72");
        int id = json(createComposition("2026-01-01", null, null), "$.id");

        MockHttpServletResponse coaches = replaceCoaches(id, 0, """
                [{"coachCode":"b1","layoutId":%d},{"coachCode":"B2","layoutId":%d},{"coachCode":"S1","layoutId":%d}]"""
                .formatted(ac3, ac3, sleeper));
        assertThat(coaches.getStatus()).isEqualTo(200);
        assertThat((List<String>) json(coaches, "$.coaches[*].coachCode")).containsExactly("B1", "B2", "S1");
        assertThat((Integer) json(coaches, "$.coaches[0].generalSeats")).isEqualTo(72);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM composition_seat cs JOIN composition_coach cc ON cc.id = cs.composition_coach_id
                WHERE cc.composition_id = ?""", Integer.class, id)).isEqualTo(216);

        // B2 seats 1-24 go to Tatkal; the side lowers of S1 become RAC berths.
        String assignments = """
                [{"coachCode":"B2","fromSeat":1,"toSeat":24,"quota":"TATKAL"},
                 {"coachCode":"S1","fromSeat":7,"toSeat":7,"quota":"GENERAL","racBerth":true},
                 {"coachCode":"S1","fromSeat":15,"toSeat":15,"quota":"GENERAL","racBerth":true}]""";
        MockHttpServletResponse assigned = send(put("/api/v1/admin/compositions/" + id + "/seat-quotas").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"assignments\":" + assignments + ",\"version\":" + version(coaches) + "}"));
        assertThat(assigned.getStatus()).isEqualTo(200);
        assertThat((Integer) json(assigned, "$.coaches[1].tatkalSeats")).isEqualTo(24);
        assertThat((Integer) json(assigned, "$.coaches[1].generalSeats")).isEqualTo(48);
        assertThat((Integer) json(assigned, "$.coaches[2].racBerths")).isEqualTo(2);
        assertThat((List<String>) json(assigned, "$.totals[*].travelClass")).containsExactly("3A", "SL");
        assertThat((Integer) json(assigned, "$.totals[0].tatkalSeats")).isEqualTo(24);

        MockHttpServletResponse seats = send(get("/api/v1/admin/compositions/" + id + "/coaches/s1/seats").with(admin));
        assertThat((Boolean) json(seats, "$[6].racBerth")).isTrue();
        assertThat((String) json(seats, "$[6].berthType")).isEqualTo("SL");

        MockHttpServletResponse published = send(post("/api/v1/admin/compositions/" + id + "/publish").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + version(assigned) + "}"));
        assertThat((String) json(published, "$.status")).isEqualTo("PUBLISHED");

        assertThat(replaceCoaches(id, version(published), "[]").getStatus()).isEqualTo(409);
        assertThat(send(delete("/api/v1/admin/compositions/" + id).with(admin)).getStatus()).isEqualTo(409);

        List<String> actions = jdbc.queryForList("SELECT action FROM audit_log WHERE entity_type = 'COMPOSITION' AND entity_id = ? ORDER BY id",
                String.class, String.valueOf(id));
        assertThat(actions).containsExactly("COMPOSITION_CREATED", "COMPOSITION_UPDATED", "COMPOSITION_QUOTAS_CHANGED",
                "COMPOSITION_PUBLISHED");
    }

    @Test
    void badCoachListsAreRefusedWithEveryProblemNamed() throws Exception {
        long sleeper = activeLayout("SL_72");
        int draftLayout = json(createLayout("CC_75"), "$.id");
        int id = json(createComposition("2026-01-01", null, null), "$.id");

        MockHttpServletResponse response = replaceCoaches(id, 0, """
                [{"coachCode":"B1","layoutId":%d},{"coachCode":"S1","layoutId":%d},{"coachCode":"S1","layoutId":%d},
                 {"coachCode":"C1","layoutId":%d},{"coachCode":"X1","layoutId":999999}]"""
                .formatted(sleeper, sleeper, sleeper, draftLayout));

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat((String) json(response, "$.code")).isEqualTo("COMPOSITION_INVALID");
        assertThat((List<String>) json(response, "$.issues")).containsExactlyInAnyOrder(
                "Coach X1: layout 999999 does not exist.",
                "Coach B1: Sleeper coaches are numbered S1, S2, ...",
                "Coach S1: the code is used twice.",
                "Coach C1: layout " + jdbc.queryForObject("SELECT code FROM coach_layout WHERE id = ?", String.class, draftLayout)
                        + " is draft; only active layouts can be used.");
    }

    @Test
    void racBerthsMustBeSideLowerAndGeneral() throws Exception {
        long sleeper = activeLayout("SL_72");
        int id = json(createComposition("2026-01-01", null, null), "$.id");
        int version = version(replaceCoaches(id, 0, "[{\"coachCode\":\"S1\",\"layoutId\":" + sleeper + "}]"));

        MockHttpServletResponse response = send(put("/api/v1/admin/compositions/" + id + "/seat-quotas").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"assignments":[{"coachCode":"S1","fromSeat":1,"toSeat":8,"quota":"GENERAL","racBerth":true},
                                        {"coachCode":"S1","fromSeat":7,"toSeat":7,"quota":"TATKAL","racBerth":true},
                                        {"coachCode":"S9","fromSeat":1,"toSeat":2,"quota":"TATKAL"}],
                         "version":%d}""".formatted(version)));

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat((List<?>) json(response, "$.issues")).hasSize(3);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM composition_seat cs JOIN composition_coach cc ON cc.id = cs.composition_coach_id
                WHERE cc.composition_id = ? AND (cs.rac_berth OR cs.quota = 'TATKAL')""", Integer.class, id))
                .as("nothing was applied").isZero();
    }

    @Test
    void aCopyKeepsCoachesAndQuotas() throws Exception {
        long ac3 = activeLayout("AC3_72");
        int original = json(createComposition("2026-01-01", "2026-06-30", null), "$.id");
        int v = version(replaceCoaches(original, 0, "[{\"coachCode\":\"B1\",\"layoutId\":" + ac3 + "}]"));
        send(put("/api/v1/admin/compositions/" + original + "/seat-quotas").with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assignments\":[{\"coachCode\":\"B1\",\"fromSeat\":60,\"toSeat\":72,\"quota\":\"TATKAL\"}],\"version\":" + v + "}"));

        MockHttpServletResponse copy = createComposition("2026-07-01", null, original);

        assertThat(copy.getStatus()).isEqualTo(201);
        assertThat((Integer) json(copy, "$.versionNo")).isEqualTo(2);
        assertThat((Integer) json(copy, "$.coaches[0].tatkalSeats")).isEqualTo(13);
    }

    @Test
    void overlappingPublishedCompositionsAreRefused() throws Exception {
        long ac3 = activeLayout("AC3_72");
        int first = json(createComposition("2026-01-01", null, null), "$.id");
        int v = version(replaceCoaches(first, 0, "[{\"coachCode\":\"B1\",\"layoutId\":" + ac3 + "}]"));
        send(post("/api/v1/admin/compositions/" + first + "/publish").with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + v + "}"));

        int second = json(createComposition("2026-03-01", null, first), "$.id");
        MockHttpServletResponse refused = send(post("/api/v1/admin/compositions/" + second + "/publish").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"));

        assertThat(refused.getStatus()).isEqualTo(409);
        assertThat((String) json(refused, "$.code")).isEqualTo("COMPOSITION_OVERLAPS_PUBLISHED");
    }

    @Test
    void aLayoutInUseCannotBeDeletedOnlyRetired() throws Exception {
        long ac3 = activeLayout("AC3_72");
        int id = json(createComposition("2026-01-01", null, null), "$.id");
        replaceCoaches(id, 0, "[{\"coachCode\":\"B1\",\"layoutId\":" + ac3 + "}]");

        assertThat(send(delete("/api/v1/admin/layouts/" + ac3).with(admin)).getStatus()).isEqualTo(409);
        MockHttpServletResponse retired = send(post("/api/v1/admin/layouts/" + ac3 + "/retire").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":1}"));
        assertThat((String) json(retired, "$.status")).isEqualTo("RETIRED");

        // The draft that uses it can no longer be published with a retired layout.
        MockHttpServletResponse view = send(get("/api/v1/admin/compositions/" + id).with(admin));
        assertThat((List<String>) json(view, "$.issues")).singleElement().asString().contains("is retired");
    }

    @Test
    void simultaneousDraftsGetDistinctVersionNumbers() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> numbers = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(5)) {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return (Integer) json(createComposition("2026-01-01", null, null), "$.versionNo");
                }));
            }
            start.countDown();
            for (Future<Integer> f : futures) {
                numbers.add(f.get());
            }
        }
        assertThat(numbers).containsExactlyInAnyOrder(1, 2, 3, 4, 5);
    }

    @Test
    void onlyAdministratorsManageFleet() throws Exception {
        RequestPostProcessor user = jwt().authorities(AuthorityUtils.createAuthorityList("ROLE_USER"));
        assertThat(send(get("/api/v1/admin/layouts").with(user)).getStatus()).isEqualTo(403);
        assertThat(send(get("/api/v1/admin/trains/" + trainId + "/compositions").with(user)).getStatus()).isEqualTo(403);
    }

    // ---- helpers --------------------------------------------------------------------------

    private MockHttpServletResponse createLayout(String template) throws Exception {
        return send(post("/api/v1/admin/layouts").with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + uniqueCode() + "\",\"name\":\"From " + template + "\",\"template\":\"" + template + "\"}"));
    }

    private long activeLayout(String template) throws Exception {
        int id = json(createLayout(template), "$.id");
        MockHttpServletResponse active = send(post("/api/v1/admin/layouts/" + id + "/activate").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"));
        assertThat(active.getStatus()).isEqualTo(200);
        return id;
    }

    private MockHttpServletResponse createComposition(String from, String to, Integer copyFrom) throws Exception {
        String body = "{\"effectiveFrom\":\"" + from + "\"" + (to == null ? "" : ",\"effectiveTo\":\"" + to + "\"")
                + (copyFrom == null ? "" : ",\"copyFromCompositionId\":" + copyFrom) + "}";
        return send(post("/api/v1/admin/trains/" + trainId + "/compositions").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private MockHttpServletResponse replaceCoaches(int id, int version, String coaches) throws Exception {
        return send(put("/api/v1/admin/compositions/" + id + "/coaches").with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"effectiveFrom\":\"2026-01-01\",\"coaches\":" + coaches + ",\"version\":" + version + "}"));
    }

    private static int version(MockHttpServletResponse response) throws Exception {
        return json(response, "$.version");
    }

    private static String uniqueCode() {
        return "T-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static <T> T json(MockHttpServletResponse response, String path) throws Exception {
        return JsonPath.read(response.getContentAsString(), path);
    }
}
