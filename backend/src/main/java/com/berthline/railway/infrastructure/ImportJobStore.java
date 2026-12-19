package com.berthline.railway.infrastructure;

import com.berthline.shared.web.PageResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads and writes import_job rows. Stats and problems are stored as JSON. */
@Component
public class ImportJobStore {

    public record ImportJob(long id, long sourceId, String sourceName, String kind, String status, JsonNode stats,
            List<String> problems, Long createdBy, Instant startedAt, Instant finishedAt, Instant createdAt) {
    }

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    ImportJobStore(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public long insert(long sourceId, String status, Object stats, List<String> problems, Long createdBy,
            OffsetDateTime startedAt, OffsetDateTime finishedAt) {
        return jdbc.queryForObject("""
                INSERT INTO import_job (source_id, kind, status, stats, errors, created_by, started_at, finished_at, created_at)
                VALUES (?, 'FULL', ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?) RETURNING id""",
                Long.class, sourceId, status, json.writeValueAsString(stats), json.writeValueAsString(problems),
                createdBy, startedAt, finishedAt, startedAt);
    }

    /** Locks the row so two simultaneous "apply" requests cannot both run. */
    public Optional<ImportJob> findForUpdate(long id) {
        return jdbc.query(SELECT + " WHERE j.id = ? FOR UPDATE OF j", this::map, id).stream().findFirst();
    }

    public Optional<ImportJob> find(long id) {
        return jdbc.query(SELECT + " WHERE j.id = ?", this::map, id).stream().findFirst();
    }

    public PageResponse<ImportJob> list(int page, int size) {
        long total = jdbc.queryForObject("SELECT count(*) FROM import_job", Long.class);
        List<ImportJob> rows = jdbc.query(SELECT + " ORDER BY j.id DESC LIMIT ? OFFSET ?", this::map, size, (long) page * size);
        return PageResponse.of(rows, page, size, total);
    }

    public void finish(long id, String status, Object stats, OffsetDateTime finishedAt) {
        jdbc.update("UPDATE import_job SET status = ?, stats = ?::jsonb, finished_at = ? WHERE id = ?",
                status, json.writeValueAsString(stats), finishedAt, id);
    }

    private static final String SELECT = """
            SELECT j.id, j.source_id, s.name AS source_name, j.kind, j.status, j.stats::text AS stats,
                   j.errors::text AS errors, j.created_by, j.started_at, j.finished_at, j.created_at
            FROM import_job j JOIN data_source s ON s.id = j.source_id""";

    private ImportJob map(ResultSet rs, int rowNum) throws SQLException {
        List<String> problems = json.readValue(rs.getString("errors"),
                json.getTypeFactory().constructCollectionType(List.class, String.class));
        return new ImportJob(rs.getLong("id"), rs.getLong("source_id"), rs.getString("source_name"),
                rs.getString("kind"), rs.getString("status"), json.readTree(rs.getString("stats")), problems,
                (Long) rs.getObject("created_by"), instant(rs, "started_at"), instant(rs, "finished_at"),
                instant(rs, "created_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
