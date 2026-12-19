package com.berthline.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

import com.berthline.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Live seat-map events and the availability cache, with real Redis. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class LiveUpdatesTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    StringRedisTemplate redis;

    private InventoryFixture fx;
    private RequestPostProcessor user;

    @BeforeEach
    void setUp() {
        fx = new InventoryFixture(jdbc, LocalDate.of(2027, 6, 7));
        long id = jdbc.queryForObject("""
                INSERT INTO app_user (email, password_hash, full_name, role, status, created_at, updated_at)
                VALUES (?, 'x', 'Traveller', 'USER', 'ACTIVE', now(), now()) RETURNING id""",
                Long.class, "user-" + UUID.randomUUID() + "@example.test");
        user = jwt().jwt(j -> j.subject(String.valueOf(id))).authorities(AuthorityUtils.createAuthorityList("ROLE_USER"));
    }

    @Test
    void aCommittedBookingReachesPagesWatchingTheRunAndARefusedOneDoesNot() throws Exception {
        MvcResult stream = mvc.perform(get("/api/v1/runs/" + fx.runId + "/events")).andExpect(request().asyncStarted()).andReturn();
        MockHttpServletResponse events = stream.getResponse();
        waitFor(events, "event:subscribed", Duration.ofSeconds(5));

        jdbc.update("""
                INSERT INTO seat_allocation (run_id, composition_id, composition_seat_id, quota, rac_berth, slot, from_seq,
                    to_seq, kind, status, created_at, updated_at)
                VALUES (?, ?, ?, 'GENERAL', false, 1, 0, 4, 'CNF', 'CONFIRMED', now(), now())""",
                fx.runId, fx.compositionId, fx.seat("S1-1"));
        assertThat(book("S1", 1).getStatus()).as("seat taken: rolled back").isEqualTo(409);
        Thread.sleep(800);
        assertThat(events.getContentAsString()).doesNotContain("seats-changed");

        assertThat(book("S1", 2).getStatus()).isEqualTo(201);
        waitFor(events, "event:seats-changed", Duration.ofSeconds(5));
        assertThat(events.getContentAsString()).contains("\"runId\":" + fx.runId);
    }

    @Test
    void cachedAvailabilityIsRefreshedTheMomentSeatsChange() throws Exception {
        assertThat(available()).isEqualTo(5);
        assertThat(redis.keys("avail:" + fx.runId + ":*")).as("the answer was cached").isNotEmpty();

        book("S1", 1);

        assertThat(available()).as("not the cached 5").isEqualTo(4);
    }

    @Test
    void unknownRunsHaveNoStream() throws Exception {
        assertThat(mvc.perform(get("/api/v1/runs/999999999/events")).andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    private int available() throws Exception {
        MockHttpServletResponse response = mvc.perform(get("/api/v1/availability").param("train", fx.trainNumber)
                .param("from", fx.stations.get(0)).param("to", fx.stations.get(4)).param("date", fx.originDate.toString()))
                .andReturn().getResponse();
        return JsonPath.read(response.getContentAsString(), "$.classes[0].available");
    }

    private MockHttpServletResponse book(String coach, int seat) throws Exception {
        String body = """
                {"train":"%s","from":"%s","to":"%s","date":"%s","travelClass":"SL","allocationMode":"MANUAL",
                 "passengers":[{"name":"Asha Rao","age":34,"gender":"F","seat":{"coachCode":"%s","seatNo":%d}}]}"""
                .formatted(fx.trainNumber, fx.stations.get(0), fx.stations.get(4), fx.originDate, coach, seat);
        return mvc.perform(post("/api/v1/bookings").with(user).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private static void waitFor(MockHttpServletResponse response, String text, Duration limit) throws Exception {
        long deadline = System.nanoTime() + limit.toNanos();
        while (!response.getContentAsString().contains(text)) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("No \"" + text + "\" within " + limit + "; received: " + response.getContentAsString());
            }
            Thread.sleep(50);
        }
    }

}
