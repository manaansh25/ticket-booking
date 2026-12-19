package com.berthline.shared.error;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.berthline.shared.config.JwtConfig;
import com.berthline.shared.config.ProblemSecurityHandler;
import com.berthline.shared.config.SecurityConfig;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Exercises the error format through a controller that exists only in this test. */
@WebMvcTest(controllers = GlobalExceptionHandlerTests.ProbeController.class)
@Import({SecurityConfig.class, JwtConfig.class, ProblemSecurityHandler.class,
        GlobalExceptionHandlerTests.ProbeController.class})
class GlobalExceptionHandlerTests {

    @Autowired
    MockMvc mvc;

    private final RequestPostProcessor signedIn = user("someone");

    @Test
    void businessErrorCarriesItsCodeAndExtraProperties() throws Exception {
        mvc.perform(get("/probe/business").with(signedIn))
                .andExpect(status().isConflict())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.detail").value("Seat already taken."))
                .andExpect(jsonPath("$.seats[0]").value("B1-25"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    void invalidBodyListsFieldsWithoutEchoingValues() throws Exception {
        mvc.perform(post("/probe/body").with(signedIn)
                        // Fixed id: a random UUID could contain "-7" by chance and fail the check below.
                        .header("X-Request-Id", "fixed-request-id")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"age\":-7}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.length()").value(2))
                .andExpect(content().string(not(containsString("-7"))));
    }

    @Test
    void invalidQueryParameterIsReportedByName() throws Exception {
        mvc.perform(get("/probe/param").param("size", "0").with(signedIn))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("size"));
    }

    @Test
    void malformedJsonIsABadRequest() throws Exception {
        mvc.perform(post("/probe/body").with(signedIn)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void unknownPathIsNotFound() throws Exception {
        mvc.perform(get("/probe/missing").with(signedIn))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void unexpectedErrorHidesInternalDetails() throws Exception {
        mvc.perform(get("/probe/crash").with(signedIn))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString("secret-internal-detail"))));
    }

    @Test
    void accessDeniedFromApplicationCodeStaysForbidden() throws Exception {
        mvc.perform(get("/probe/denied").with(signedIn))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    record ProbeRequest(@NotBlank String name, @Min(0) int age) {
    }

    @RestController
    static class ProbeController {

        @GetMapping("/probe/business")
        void business() {
            throw new ApiException(CommonError.CONFLICT, "Seat already taken.", Map.of("seats", List.of("B1-25")));
        }

        @PostMapping("/probe/body")
        void body(@Valid @RequestBody ProbeRequest request) {
        }

        @GetMapping("/probe/param")
        void param(@RequestParam @Min(1) int size) {
        }

        @GetMapping("/probe/crash")
        void crash() {
            throw new IllegalStateException("secret-internal-detail");
        }

        @GetMapping("/probe/denied")
        void denied() {
            throw new AccessDeniedException("nope");
        }
    }
}
