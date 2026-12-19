package com.berthline.shared.audit;

import com.berthline.shared.web.PageResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes and reads the audit trail. {@link #record} refuses to run outside a transaction:
 * the entry must commit or roll back together with the change it describes.
 * Never pass objects that contain secrets (password hashes, tokens).
 */
@Service
public class AuditService {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Clock clock;

    AuditService(JdbcTemplate jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String action, String entityType, Object entityId, Object before, Object after) {
        jdbc.update("""
                INSERT INTO audit_log (actor_id, action, entity_type, entity_id, before_state, after_state,
                                       request_id, ip_address, created_at)
                VALUES (?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?)""",
                currentActor(), action, entityType, String.valueOf(entityId),
                toJson(before), toJson(after),
                MDC.get("requestId"), clientAddress(),
                OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
    }

    /** Newest first. Every filter is optional. */
    @Transactional(readOnly = true)
    public PageResponse<AuditEntry> search(String entityType, String entityId, Long actorId, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE true");
        List<Object> args = new ArrayList<>();
        if (entityType != null && !entityType.isBlank()) {
            where.append(" AND entity_type = ?");
            args.add(entityType);
        }
        if (entityId != null && !entityId.isBlank()) {
            where.append(" AND entity_id = ?");
            args.add(entityId);
        }
        if (actorId != null) {
            where.append(" AND actor_id = ?");
            args.add(actorId);
        }
        long total = jdbc.queryForObject("SELECT count(*) FROM audit_log" + where, Long.class, args.toArray());

        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        List<AuditEntry> rows = jdbc.query("""
                SELECT id, actor_id, action, entity_type, entity_id, before_state::text, after_state::text,
                       request_id, ip_address, created_at
                FROM audit_log""" + where + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                this::toEntry, pageArgs.toArray());
        return PageResponse.of(rows, page, size, total);
    }

    private AuditEntry toEntry(ResultSet rs, int rowNum) throws SQLException {
        return new AuditEntry(rs.getLong("id"), (Long) rs.getObject("actor_id"), rs.getString("action"),
                rs.getString("entity_type"), rs.getString("entity_id"),
                toTree(rs.getString("before_state")), toTree(rs.getString("after_state")),
                rs.getString("request_id"), rs.getString("ip_address"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    private JsonNode toTree(String text) {
        return text == null ? null : json.readTree(text);
    }

    private String toJson(Object value) {
        return value == null ? null : json.writeValueAsString(value);
    }

    private static Long currentActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof Jwt jwt
                ? Long.valueOf(jwt.getSubject())
                : null;
    }

    private static String clientAddress() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest().getRemoteAddr()
                : null;
    }
}
