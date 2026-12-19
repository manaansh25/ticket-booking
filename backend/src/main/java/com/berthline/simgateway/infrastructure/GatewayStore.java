package com.berthline.simgateway.infrastructure;

import com.berthline.simgateway.SimGatewayApi.Status;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class GatewayStore {

    public record Session(UUID id, String merchantRef, BigDecimal amount, String currency, Status status, String callbackUrl,
            OffsetDateTime createdAt) {
    }

    private final JdbcTemplate jdbc;

    GatewayStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void create(UUID id, String merchantRef, BigDecimal amount, String callbackUrl) {
        jdbc.update("""
                INSERT INTO gateway_session (id, merchant_ref, amount, currency, status, callback_url, created_at, updated_at)
                VALUES (?, ?, ?, 'INR', 'CREATED', ?, clock_timestamp(), clock_timestamp())""", id, merchantRef, amount, callbackUrl);
    }

    public Optional<Session> find(UUID id) {
        return jdbc.query("""
                SELECT id, merchant_ref, amount, currency, status, callback_url, created_at FROM gateway_session WHERE id = ?""",
                (rs, n) -> new Session(rs.getObject(1, UUID.class), rs.getString(2), rs.getBigDecimal(3), rs.getString(4),
                        Status.valueOf(rs.getString(5)), rs.getString(6), rs.getObject(7, OffsetDateTime.class)), id)
                .stream().findFirst();
    }

    /** Moves a session on, only from an unfinished state. Returns false if it had already finished. */
    public boolean finish(UUID id, Status status) {
        return jdbc.update("""
                UPDATE gateway_session SET status = ?, updated_at = clock_timestamp()
                WHERE id = ? AND status IN ('CREATED', 'PENDING')""", status.name(), id) == 1;
    }

    public Optional<Session> lock(UUID id) {
        jdbc.query("SELECT id FROM gateway_session WHERE id = ? FOR UPDATE", (rs, n) -> 1, id);
        return find(id);
    }

    public Optional<UUID> refundByMerchantRef(String merchantRef) {
        return jdbc.query("SELECT id FROM gateway_refund WHERE merchant_ref = ?", (rs, n) -> rs.getObject(1, UUID.class), merchantRef)
                .stream().findFirst();
    }

    public void recordRefund(UUID refundId, String merchantRef, UUID sessionId, BigDecimal amount) {
        jdbc.update("""
                INSERT INTO gateway_refund (id, merchant_ref, session_id, amount, created_at)
                VALUES (?, ?, ?, ?, clock_timestamp())""", refundId, merchantRef, sessionId, amount);
    }

    public BigDecimal refunded(UUID sessionId) {
        return jdbc.queryForObject("SELECT coalesce(sum(amount), 0) FROM gateway_refund WHERE session_id = ?", BigDecimal.class, sessionId);
    }
}
