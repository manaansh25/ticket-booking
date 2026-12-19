package com.berthline.shared.audit;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** One row of the audit trail as shown to administrators. */
public record AuditEntry(
        long id,
        Long actorId,
        String action,
        String entityType,
        String entityId,
        JsonNode before,
        JsonNode after,
        String requestId,
        String ipAddress,
        Instant createdAt) {
}
