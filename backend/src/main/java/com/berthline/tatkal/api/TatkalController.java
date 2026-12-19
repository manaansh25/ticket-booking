package com.berthline.tatkal.api;

import com.berthline.tatkal.TatkalApi.Policy;
import com.berthline.tatkal.application.TatkalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.LocalTime;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The Tatkal rules in force, for everyone to read. */
@Tag(name = "Tatkal", description = "Simulated Tatkal rules: opening times, limits")
@SecurityRequirements // public
@RestController
public class TatkalController {

    private final TatkalService tatkal;

    TatkalController(TatkalService tatkal) {
        this.tatkal = tatkal;
    }

    @Operation(summary = "Tatkal rules per class group (AC: 1A 2A 3A CC EC; NON_AC: SL)")
    @GetMapping("/api/v1/tatkal/policies")
    public List<Policy> policies() {
        return tatkal.all();
    }

    /** Body of the admin update; also used by {@link TatkalAdminController}. */
    record UpdatePolicyRequest(
            @NotNull @Min(0) @Max(10) Integer opensDaysBefore,
            @NotNull LocalTime opensAt,
            @NotNull @Min(1) @Max(6) Integer maxPassengers,
            @NotNull Boolean requiresVerifiedUser,
            @NotNull Boolean refundOnConfirmedCancel,
            @NotNull Boolean active,
            @NotNull Integer version) {
    }

}
