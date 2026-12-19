package com.berthline.payment.infrastructure;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class RefundStore {

    public record Refund(long id, UUID publicRef, long bookingId, long paymentId, BigDecimal amount, String reason,
            String status, int attempts, UUID gatewayRefundId, Instant createdAt, Instant processedAt) {
    }

    /** What a refund needs to be sent: the gateway session the money was paid through. */
    public record PendingRefund(long id, UUID publicRef, UUID sessionId, BigDecimal amount, int attempts, long bookingId,
            long userId, String reason) {
    }

    /** At most one refund per cancellation (unique index): a repeat does nothing and returns false. */
    public boolean createCancellationRefund(long bookingId, long paymentId, long cancellationId, BigDecimal amount) {
        return jdbc.update("""
                INSERT INTO refund (public_ref, booking_id, payment_id, amount, reason, status, cancellation_id, created_at)
                VALUES (?, ?, ?, ?, 'CANCELLATION', 'PENDING', ?, clock_timestamp())
                ON CONFLICT (cancellation_id) WHERE cancellation_id IS NOT NULL DO NOTHING""",
                UUID.randomUUID(), bookingId, paymentId, amount, cancellationId) == 1;
    }

    private final JdbcTemplate jdbc;

    RefundStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** At most one late-payment refund per payment (unique index): a repeat does nothing and returns false. */
    public boolean createLatePaymentRefund(long bookingId, long paymentId, BigDecimal amount) {
        return jdbc.update("""
                INSERT INTO refund (public_ref, booking_id, payment_id, amount, reason, status, created_at)
                VALUES (?, ?, ?, ?, 'PAYMENT_AFTER_EXPIRY', 'PENDING', clock_timestamp())
                ON CONFLICT (payment_id) WHERE reason = 'PAYMENT_AFTER_EXPIRY' DO NOTHING""",
                UUID.randomUUID(), bookingId, paymentId, amount) == 1;
    }

    /** Pending refunds, locked; others running the same job skip them. */
    public List<PendingRefund> lockPending(int limit) {
        return jdbc.query("""
                SELECT r.id, r.public_ref, p.gateway_session_id, r.amount, r.attempts, r.booking_id, p.user_id, r.reason
                FROM refund r JOIN payment p ON p.id = r.payment_id
                WHERE r.status = 'PENDING' ORDER BY r.created_at LIMIT ? FOR UPDATE OF r SKIP LOCKED""",
                (rs, n) -> new PendingRefund(rs.getLong(1), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                        rs.getBigDecimal(4), rs.getInt(5), rs.getLong(6), rs.getLong(7), rs.getString(8)),
                limit);
    }

    public void processed(long refundId, UUID gatewayRefundId) {
        jdbc.update("""
                UPDATE refund SET status = 'PROCESSED', gateway_refund_id = ?, attempts = attempts + 1,
                    processed_at = clock_timestamp() WHERE id = ?""", gatewayRefundId, refundId);
    }

    public void attemptFailed(long refundId, int maxAttempts) {
        jdbc.update("""
                UPDATE refund SET attempts = attempts + 1,
                    status = CASE WHEN attempts + 1 >= ? THEN 'FAILED' ELSE 'PENDING' END WHERE id = ?""",
                maxAttempts, refundId);
    }

    public List<Refund> forBooking(long bookingId) {
        return jdbc.query("""
                SELECT id, public_ref, booking_id, payment_id, amount, reason, status, attempts, gateway_refund_id,
                       created_at, processed_at
                FROM refund WHERE booking_id = ? ORDER BY id""",
                (rs, n) -> new Refund(rs.getLong(1), rs.getObject(2, UUID.class), rs.getLong(3), rs.getLong(4),
                        rs.getBigDecimal(5), rs.getString(6), rs.getString(7), rs.getInt(8), rs.getObject(9, UUID.class),
                        instant(rs.getTimestamp(10)), instant(rs.getTimestamp(11))),
                bookingId);
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
