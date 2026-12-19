package com.berthline.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.berthline.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** End-to-end account flows against real PostgreSQL and Redis. */
@SpringBootTest(properties = {
        "berthline.security.allowed-origins=http://localhost:5173",
        "berthline.security.refresh-cookie-secure=true", // the local profile turns this off
        "berthline.admin.email=Admin@Example.test",
        "berthline.admin.password=admin-test-password"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AuthFlowTests {

    private static final String PASSWORD = "correct horse 42";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void registerThenReadAndUpdateOwnProfile() throws Exception {
        String email = newEmail();
        MockHttpServletResponse registered = register(email);

        assertThat(registered.getStatus()).isEqualTo(201);
        assertThat(registered.getHeader("Set-Cookie"))
                .contains("HttpOnly", "SameSite=Strict", "Secure", "Path=/api/v1/auth");
        assertThat(registered.getContentAsString()).doesNotContain("passwordHash", PASSWORD);

        String token = json(registered, "$.accessToken");
        MockHttpServletResponse me = send(get("/api/v1/me").header("Authorization", "Bearer " + token));
        assertThat(me.getStatus()).isEqualTo(200);
        assertThat((String) json(me, "$.email")).isEqualTo(email);
        assertThat((String) json(me, "$.role")).isEqualTo("USER");

        MockHttpServletResponse updated = send(patch("/api/v1/me").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"phone\":\"+919800000000\"}"));
        assertThat((String) json(updated, "$.phone")).isEqualTo("+919800000000");
        assertThat((String) json(updated, "$.fullName")).isEqualTo("Test Traveller");

        String hash = jdbc.queryForObject(
                "SELECT password_hash FROM app_user WHERE email = ?", String.class, email);
        assertThat(hash).startsWith("$2a$12$");
    }

    @Test
    void emailsAreUniqueIgnoringCase() throws Exception {
        String email = newEmail();
        register(email);
        MockHttpServletResponse again = register(email.toUpperCase());

        assertThat(again.getStatus()).isEqualTo(409);
        assertThat((String) json(again, "$.code")).isEqualTo("EMAIL_ALREADY_REGISTERED");
    }

    @Test
    void roleCannotBeChosenAtSignUp() throws Exception {
        MockHttpServletResponse response = send(jsonPost("/api/v1/auth/register",
                "{\"email\":\"%s\",\"password\":\"%s\",\"fullName\":\"X\",\"role\":\"ADMIN\"}"
                        .formatted(newEmail(), PASSWORD)));
        // Unknown properties are ignored or rejected; either way no admin is created.
        if (response.getStatus() == 201) {
            assertThat((String) json(response, "$.user.role")).isEqualTo("USER");
        } else {
            assertThat(response.getStatus()).isEqualTo(400);
        }
    }

    @Test
    void shortPasswordIsRejected() throws Exception {
        MockHttpServletResponse response = send(jsonPost("/api/v1/auth/register",
                "{\"email\":\"%s\",\"password\":\"short\",\"fullName\":\"X\"}".formatted(newEmail())));

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat((String) json(response, "$.errors[0].field")).isEqualTo("password");
    }

    @Test
    void wrongPasswordAndUnknownEmailLookIdentical() throws Exception {
        String email = newEmail();
        register(email);

        MockHttpServletResponse wrong = login(email, "not the password");
        MockHttpServletResponse unknown = login(newEmail(), "not the password");

        assertThat(wrong.getStatus()).isEqualTo(401);
        assertThat(unknown.getStatus()).isEqualTo(401);
        assertThat((String) json(wrong, "$.detail")).isEqualTo(json(unknown, "$.detail"));
    }

    @Test
    void repeatedFailuresAreRateLimited() throws Exception {
        String email = newEmail();
        register(email);
        for (int i = 0; i < 5; i++) {
            assertThat(login(email, "wrong password " + i).getStatus()).isEqualTo(401);
        }
        MockHttpServletResponse blocked = login(email, PASSWORD);

        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat((String) json(blocked, "$.code")).isEqualTo("TOO_MANY_ATTEMPTS");
    }

    @Test
    void reusingARefreshTokenRevokesTheWholeSession() throws Exception {
        Cookie first = refreshCookie(register(newEmail()));

        MockHttpServletResponse rotated = refresh(first);
        assertThat(rotated.getStatus()).isEqualTo(200);
        Cookie second = refreshCookie(rotated);
        assertThat(second.getValue()).isNotEqualTo(first.getValue());

        assertThat(refresh(first).getStatus()).isEqualTo(401);   // replayed
        assertThat(refresh(second).getStatus()).isEqualTo(401);  // so its successor dies too
    }

    @Test
    void logoutEndsTheSession() throws Exception {
        Cookie cookie = refreshCookie(register(newEmail()));

        assertThat(send(post("/api/v1/auth/logout").cookie(cookie)).getStatus()).isEqualTo(204);
        assertThat(refresh(cookie).getStatus()).isEqualTo(401);
    }

    @Test
    void refreshFromAnUnknownOriginIsRejected() throws Exception {
        Cookie cookie = refreshCookie(register(newEmail()));

        MockHttpServletResponse response = send(post("/api/v1/auth/refresh").cookie(cookie)
                .header("Origin", "https://attacker.example"));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(refresh(cookie).getStatus()).isEqualTo(200); // token was not consumed
    }

    @Test
    void changingThePasswordSignsOutOtherSessions() throws Exception {
        String email = newEmail();
        MockHttpServletResponse registered = register(email);
        String token = json(registered, "$.accessToken");

        MockHttpServletResponse changed = send(post("/api/v1/me/password")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"%s\",\"newPassword\":\"another horse 43\"}".formatted(PASSWORD)));

        assertThat(changed.getStatus()).isEqualTo(204);
        assertThat(refresh(refreshCookie(registered)).getStatus()).isEqualTo(401);
        assertThat(login(email, PASSWORD).getStatus()).isEqualTo(401);
        assertThat(login(email, "another horse 43").getStatus()).isEqualTo(200);
    }

    @Test
    void configuredAdministratorIsCreatedAtStartup() throws Exception {
        MockHttpServletResponse response = login("admin@example.test", "admin-test-password");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat((String) json(response, "$.user.role")).isEqualTo("ADMIN");
        String token = json(response, "$.accessToken");
        // Past the role check; 404 only because no admin endpoint exists yet.
        assertThat(send(get("/api/v1/admin/anything").header("Authorization", "Bearer " + token)).getStatus())
                .isEqualTo(404);
    }

    @Test
    void simultaneousSignUpsWithOneEmailCreateOneAccount() throws Exception {
        String email = newEmail();

        List<Integer> statuses = inParallel(8, () -> register(email).getStatus());

        assertThat(statuses).containsOnly(201, 409);
        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
    }

    @Test
    void simultaneousRefreshesWithOneTokenSucceedOnce() throws Exception {
        Cookie cookie = refreshCookie(register(newEmail()));

        List<Integer> statuses = inParallel(8, () -> refresh(cookie).getStatus());

        assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 401).hasSize(7);
    }

    /** Releases all threads at the same moment to provoke real races. */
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

    private static String newEmail() {
        return "user-" + UUID.randomUUID() + "@example.test";
    }

    private MockHttpServletResponse register(String email) throws Exception {
        return send(jsonPost("/api/v1/auth/register",
                "{\"email\":\"%s\",\"password\":\"%s\",\"fullName\":\"Test Traveller\"}".formatted(email, PASSWORD)));
    }

    private MockHttpServletResponse login(String email, String password) throws Exception {
        return send(jsonPost("/api/v1/auth/login",
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)));
    }

    private MockHttpServletResponse refresh(Cookie cookie) throws Exception {
        return send(post("/api/v1/auth/refresh").cookie(cookie));
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private static MockHttpServletRequestBuilder jsonPost(String path, String body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static Cookie refreshCookie(MockHttpServletResponse response) {
        Cookie cookie = response.getCookie("berthline_refresh");
        assertThat(cookie).isNotNull();
        return cookie;
    }

    private static <T> T json(MockHttpServletResponse response, String path) throws Exception {
        return JsonPath.read(response.getContentAsString(), path);
    }
}
