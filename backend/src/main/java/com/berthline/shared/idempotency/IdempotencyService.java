package com.berthline.shared.idempotency;

import com.berthline.shared.error.ApiException;
import com.berthline.shared.error.CommonError;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Makes a request safe to retry. Use both methods inside the business transaction:
 * <ol>
 *   <li>{@link #claim}: the first request inserts the key and proceeds. A request with the same key
 *       that arrives while the first is still running waits on the unique index, then sees its result.</li>
 *   <li>{@link #complete}: stores the response with the business change, in the same commit.</li>
 * </ol>
 * A failed request rolls back its claim, so the client may retry it with the same key. Only
 * successful results are replayed. Keys live for 24 hours.
 */
@Service
public class IdempotencyService {

    /** A response saved by an earlier request with the same key. */
    public record StoredResponse(int status, String body) {
    }

    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9_-]{8,64}$");

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    IdempotencyService(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public static void requireValidKey(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new ApiException(CommonError.IDEMPOTENCY_KEY_REQUIRED,
                    "Send an Idempotency-Key header of 8 to 64 letters, digits, dashes or underscores, unique per attempt.");
        }
    }

    /** SHA-256 of the request as JSON, so the same key cannot be reused for a different request. */
    public String hash(Object request) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(request).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Empty: this request owns the key and should proceed. Present: replay the stored response. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<StoredResponse> claim(long userId, String operation, String key, String requestHash) {
        int claimed = jdbc.update("""
                INSERT INTO idempotency_record (user_id, operation, idem_key, request_hash, status, created_at, expires_at)
                VALUES (?, ?, ?, ?, 'IN_PROGRESS', clock_timestamp(), clock_timestamp() + interval '24 hours')
                ON CONFLICT (user_id, operation, idem_key) DO UPDATE
                    SET request_hash = EXCLUDED.request_hash, status = 'IN_PROGRESS', response_status = NULL,
                        response_body = NULL, created_at = EXCLUDED.created_at, expires_at = EXCLUDED.expires_at
                    WHERE idempotency_record.expires_at <= clock_timestamp()""",
                userId, operation, key, requestHash);
        if (claimed == 1) {
            return Optional.empty();
        }
        List<Object[]> rows = jdbc.query("""
                SELECT request_hash, status, response_status, response_body::text FROM idempotency_record
                WHERE user_id = ? AND operation = ? AND idem_key = ?""",
                (rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getObject(3), rs.getString(4)},
                userId, operation, key);
        Object[] row = rows.getFirst();
        if (!requestHash.equals(row[0])) {
            throw new ApiException(CommonError.IDEMPOTENCY_KEY_REUSED,
                    "This Idempotency-Key was already used for a different request. Use a new key for a new request.");
        }
        if (!"COMPLETED".equals(row[1])) {
            throw new ApiException(CommonError.REQUEST_IN_PROGRESS, "The first request with this key is still running.");
        }
        return Optional.of(new StoredResponse(((Number) row[2]).intValue(), (String) row[3]));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String complete(long userId, String operation, String key, int status, Object response) {
        String body = json.writeValueAsString(response);
        jdbc.update("""
                UPDATE idempotency_record SET status = 'COMPLETED', response_status = ?, response_body = ?::jsonb
                WHERE user_id = ? AND operation = ? AND idem_key = ?""", status, body, userId, operation, key);
        return body;
    }
}
