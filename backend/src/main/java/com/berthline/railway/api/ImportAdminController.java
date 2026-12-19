package com.berthline.railway.api;

import com.berthline.railway.application.ImportService;
import com.berthline.railway.infrastructure.ImportJobStore.ImportJob;
import com.berthline.shared.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.LocalDate;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin: data import", description = "Validate, then apply, the datameet/railways dataset")
@RestController
@RequestMapping("/api/v1/admin/imports")
@PreAuthorize("hasRole('ADMIN')")
public class ImportAdminController {

    record ValidateRequest(LocalDate effectiveFrom) {
    }

    private final ImportService imports;

    ImportAdminController(ImportService imports) {
        this.imports = imports;
    }

    @Operation(summary = "Dry run: read the dataset and report what would be imported. Writes no railway data.")
    @PostMapping("/datameet")
    public ResponseEntity<ImportJob> validate(@RequestBody(required = false) ValidateRequest request) {
        ImportJob job = imports.validate(request == null ? null : request.effectiveFrom());
        return ResponseEntity.created(URI.create("/api/v1/admin/imports/" + job.id())).body(job);
    }

    @Operation(summary = "Apply a validated import in one transaction")
    @PostMapping("/{id}/apply")
    public ImportJob apply(@PathVariable long id) {
        return imports.apply(id);
    }

    @Operation(summary = "Get an import with its report")
    @GetMapping("/{id}")
    public ImportJob get(@PathVariable long id) {
        return imports.get(id);
    }

    @Operation(summary = "List imports, newest first")
    @GetMapping
    public PageResponse<ImportJob> list(@RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return imports.list(page, size);
    }
}
