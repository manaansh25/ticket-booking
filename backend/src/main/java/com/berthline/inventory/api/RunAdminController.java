package com.berthline.inventory.api;

import com.berthline.inventory.application.RunAdminService;
import com.berthline.inventory.application.RunAdminService.GenerateResult;
import com.berthline.inventory.infrastructure.RunStore.RunRow;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin: train runs", description = "Dated departures that seats are sold on")
@RestController
@RequestMapping("/api/v1/admin/runs")
@PreAuthorize("hasRole('ADMIN')")
public class RunAdminController {

    record GenerateRequest(LocalDate from, LocalDate to) {
    }

    private final RunAdminService runs;

    RunAdminController(RunAdminService runs) {
        this.runs = runs;
    }

    @Operation(summary = "Create missing runs for a date range (default: the booking window). Also runs daily at 02:00.")
    @PostMapping("/generate")
    public GenerateResult generate(@RequestBody(required = false) GenerateRequest request) {
        return runs.generate(request == null ? null : request.from(), request == null ? null : request.to());
    }

    @Operation(summary = "List runs, optionally for one train or origin date (at most 200)")
    @GetMapping
    public List<RunRow> list(@RequestParam(required = false) String train,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return runs.list(train, date);
    }
}
