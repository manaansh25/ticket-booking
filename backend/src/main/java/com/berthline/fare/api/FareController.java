package com.berthline.fare.api;

import com.berthline.fare.FareApi.FareQuote;
import com.berthline.fare.FareApi.FareRequest;
import com.berthline.fare.application.FareService;
import com.berthline.fare.domain.FareRules;
import com.berthline.fare.infrastructure.FareRuleStore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only fare administration for now; editing rule sets comes with the admin screens (Phase 10). */
@Tag(name = "Admin: fares", description = "Simulated fare rules (not Indian Railways fares)")
@RestController
@RequestMapping("/api/v1/admin/fare-rule-sets")
@PreAuthorize("hasRole('ADMIN')")
public class FareController {

    record PreviewRequest(
            @NotBlank @Size(max = 3) String travelClass,
            @NotBlank @Pattern(regexp = "^(GENERAL|TATKAL)$") String quota,
            @NotBlank @Size(max = 30) String trainCategory,
            @NotNull @Min(1) @Max(10000) Integer distanceKm,
            @NotNull LocalDate journeyDate,
            @NotNull @Size(min = 1, max = 6) List<@NotNull @Min(0) @Max(125) Integer> passengerAges) {
    }

    private final FareService fares;

    FareController(FareService fares) {
        this.fares = fares;
    }

    @Operation(summary = "List fare rule sets")
    @GetMapping
    public List<FareRuleStore.RuleSetSummary> list() {
        return fares.list();
    }

    @Operation(summary = "One rule set with all its rates")
    @GetMapping("/{id}")
    public FareRules get(@PathVariable long id) {
        return fares.get(id);
    }

    @Operation(summary = "Compute a fare with the rule set in force on the journey date")
    @PostMapping("/preview")
    public FareQuote preview(@Valid @RequestBody PreviewRequest r) {
        return fares.quote(new FareRequest(r.travelClass().toUpperCase(), r.quota(), r.trainCategory().toUpperCase(),
                r.distanceKm(), r.journeyDate(), r.passengerAges()));
    }
}
