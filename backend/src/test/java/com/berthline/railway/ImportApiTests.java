package com.berthline.railway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.berthline.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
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
 * Validate and apply the fixture dataset through the API. Ordered, because importing changes the
 * shared database: the first test sees an empty database, the later ones a populated one.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ImportApiTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private RequestPostProcessor admin;

    @BeforeEach
    void admin() {
        long id = jdbc.queryForObject("""
                INSERT INTO app_user (email, password_hash, full_name, role, status, created_at, updated_at)
                VALUES (?, 'x', 'Test Admin', 'ADMIN', 'ACTIVE', now(), now()) RETURNING id""",
                Long.class, "admin-" + UUID.randomUUID() + "@example.test");
        admin = jwt().jwt(j -> j.subject(String.valueOf(id))).authorities(AuthorityUtils.createAuthorityList("ROLE_ADMIN"));
    }

    @Test
    @Order(1)
    void validateReportsWithoutWritingThenApplyWritesEverything() throws Exception {
        // An administrator already maintains Surat; the import must not overwrite it.
        jdbc.update("INSERT INTO station (code, name, created_at, updated_at) VALUES ('ST', 'Surat (edited by admin)', now(), now())");

        MockHttpServletResponse validated = send(post("/api/v1/admin/imports/datameet").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"effectiveFrom\":\"2026-12-01\"}"));
        assertThat(validated.getStatus()).isEqualTo(201);
        assertThat((String) json(validated, "$.status")).isEqualTo("VALIDATED");
        assertThat((Integer) json(validated, "$.stats.counts.timetablesAccepted")).isEqualTo(2);
        assertThat((List<?>) json(validated, "$.problems")).isNotEmpty();
        assertThat(trainCount("12951")).as("a dry run writes nothing").isZero();

        int jobId = json(validated, "$.id");
        MockHttpServletResponse applied = send(post("/api/v1/admin/imports/" + jobId + "/apply").with(admin));
        assertThat(applied.getStatus()).isEqualTo(200);
        assertThat((String) json(applied, "$.status")).isEqualTo("APPLIED");
        assertThat((Integer) json(applied, "$.stats.applied.timetablesCreated")).isEqualTo(2);
        assertThat((Integer) json(applied, "$.stats.applied.stationsKeptAsEdited")).isEqualTo(1);

        assertThat(trainCount("12951")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT name FROM station WHERE code = 'ST'", String.class))
                .isEqualTo("Surat (edited by admin)");
        assertThat(jdbc.queryForMap("""
                SELECT v.status, v.running_days::int AS running_days, v.effective_from::text AS effective_from,
                       v.distances_estimated, v.running_days_assumed, count(s.*) AS stops
                FROM route_version v JOIN train t ON t.id = v.train_id JOIN route_stop s ON s.route_version_id = v.id
                WHERE t.number = '12951' GROUP BY v.id""")).containsEntry("status", "PUBLISHED")
                .containsEntry("running_days", 127)
                .containsEntry("effective_from", "2026-12-01")
                .containsEntry("distances_estimated", true)
                .containsEntry("running_days_assumed", true)
                .containsEntry("stops", 6L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'IMPORT_APPLIED' AND entity_id = ?",
                Integer.class, String.valueOf(jobId))).isEqualTo(1);

        MockHttpServletResponse again = send(post("/api/v1/admin/imports/" + jobId + "/apply").with(admin));
        assertThat(again.getStatus()).isEqualTo(409);
        assertThat((String) json(again, "$.code")).isEqualTo("IMPORT_NOT_APPLICABLE");
    }

    @Test
    @Order(2)
    void aRepeatedImportUpdatesInPlaceAndLeavesManagedTimetablesAlone() throws Exception {
        int stationsBefore = jdbc.queryForObject("SELECT count(*) FROM station", Integer.class);

        int jobId = json(send(post("/api/v1/admin/imports/datameet").with(admin)), "$.id");
        MockHttpServletResponse applied = send(post("/api/v1/admin/imports/" + jobId + "/apply").with(admin));

        assertThat((Integer) json(applied, "$.stats.applied.stationsInserted")).isZero();
        assertThat((Integer) json(applied, "$.stats.applied.timetablesCreated")).isZero();
        assertThat((Integer) json(applied, "$.stats.applied.timetablesSkippedAlreadyManaged")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM station", Integer.class)).isEqualTo(stationsBefore);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM route_version v JOIN train t ON t.id = v.train_id WHERE t.number = '12951'",
                Integer.class)).isEqualTo(1);
    }

    @Test
    @Order(3)
    void twoSimultaneousAppliesOfOneImportRunOnce() throws Exception {
        int jobId = json(send(post("/api/v1/admin/imports/datameet").with(admin)), "$.id");

        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return send(post("/api/v1/admin/imports/" + jobId + "/apply").with(admin)).getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }
        }

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'IMPORT_APPLIED' AND entity_id = ?",
                Integer.class, String.valueOf(jobId))).isEqualTo(1);
    }

    @Test
    @Order(4)
    void importsAreListedAndOnlyForAdministrators() throws Exception {
        MockHttpServletResponse list = send(get("/api/v1/admin/imports").with(admin));
        assertThat((Integer) json(list, "$.totalElements")).isGreaterThanOrEqualTo(3);
        assertThat((String) json(list, "$.content[0].sourceName")).isEqualTo("datameet/railways");

        RequestPostProcessor user = jwt().authorities(AuthorityUtils.createAuthorityList("ROLE_USER"));
        assertThat(send(post("/api/v1/admin/imports/datameet").with(user)).getStatus()).isEqualTo(403);
    }

    private int trainCount(String number) {
        return jdbc.queryForObject("SELECT count(*) FROM train WHERE number = ?", Integer.class, number);
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static <T> T json(MockHttpServletResponse response, String path) throws Exception {
        return JsonPath.read(response.getContentAsString(), path);
    }
}
