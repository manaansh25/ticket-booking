package com.berthline.admin.api;

import com.berthline.shared.audit.AuditEntry;
import com.berthline.shared.audit.AuditService;
import com.berthline.shared.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin: audit log", description = "Read-only history of administrative changes")
@RestController
@RequestMapping("/api/v1/admin/audit-logs")
@PreAuthorize("hasRole('ADMIN')")
public class AuditLogController {

    private final AuditService audit;

    AuditLogController(AuditService audit) {
        this.audit = audit;
    }

    @Operation(summary = "Search the audit trail, newest first")
    @GetMapping
    public PageResponse<AuditEntry> search(
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) String entityId,
            @RequestParam(required = false) Long actorId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return audit.search(entityType, entityId, actorId, page, size);
    }
}
