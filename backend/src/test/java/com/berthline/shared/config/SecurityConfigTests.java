package com.berthline.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Web-layer slice test (no database): verifies the access rules.
 */
@WebMvcTest(controllers = SecurityConfigTests.AdminProbe.class)
@Import({SecurityConfig.class, JwtConfig.class, ProblemSecurityHandler.class, SecurityConfigTests.AdminProbe.class})
class SecurityConfigTests {

    @Autowired
    MockMvc mvc;

    @Test
    void anonymousRequestGetsAProblemResponseWithRequestId() throws Exception {
        mvc.perform(get("/api/v1/bookings").header("X-Request-Id", "test-request-1"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(header().string("X-Request-Id", "test-request-1"))
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.requestId").value("test-request-1"))
                .andExpect(jsonPath("$.instance").value("/api/v1/bookings"));
    }

    @Test
    void forgedTokenIsRejected() throws Exception {
        mvc.perform(get("/api/v1/bookings").header("Authorization", "Bearer not.a.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void adminPathsRequireTheAdminRole() throws Exception {
        mvc.perform(get("/api/v1/admin/probe").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_USER"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v1/admin/probe").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk());
    }

    @Test
    void apiDocsArePublic() throws Exception {
        // The security layer must let the request through. Whether springdoc answers 200
        // or the slice has no handler (404) is irrelevant here; it just must not be 401/403.
        mvc.perform(get("/v3/api-docs"))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isNotIn(401, 403));
    }

    @RestController
    static class AdminProbe {

        @GetMapping("/api/v1/admin/probe")
        String probe() {
            return "ok";
        }
    }
}
