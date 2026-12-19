package com.berthline.payment.infrastructure;

import com.berthline.payment.domain.PaymentStatus;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Payment rows and accepted gateway callbacks. Times come from the database clock. */
@Repository
public class PaymentStore {

    public record Payment(long id, UUID publicRef, long bookingId, long userId, BigDecimal amount, String currency,
            PaymentStatus status, UUID gatewaySessionId, boolean confirmedBooking, Instant createdAt, Instant updatedAt,
            Instant completedAt) {
    }

    private static final String COLUMNS = """
            id, public_ref, booking_id, user_id, amount, currency, status, gateway_session_id, confirmed_booking,
            created_at, updated_at, completed_at""";

    private static final RowMapper<Payment> ROW = PaymentStore::map;

    private final JdbcTemplate jdbc;

    PaymentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(UUID publicRef, long bookingId, long userId, BigDecimal amount) {
        return jdbc.queryForObject("""
                INSERT INTO payment (public_ref, booking_id, user_id, amount, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'INITIATED', clock_timestamp(), clock_timestamp()) RETURNING id""",
                Long.class, publicRef, bookingId, userId, amount);
    }

    public void attachSession(long paymentId, UUID sessionId) {
        jdbc.update("UPDATE payment SET gateway_session_id = ? WHERE id = ?", sessionId, paymentId);
    }

    public Optional<Payment> openForBooking(long bookingId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payment WHERE booking_id = ? AND status IN ('INITIATED', 'PENDING')",
                ROW, bookingId).stream().findFirst();
    }

    public Optional<Payment> bySession(UUID sessionId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payment WHERE gateway_session_id = ?", ROW, sessionId)
                .stream().findFirst();
    }

    /** Lock order: the booking must already be locked by the caller. */
    public Optional<Payment> lock(long paymentId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payment WHERE id = ? FOR UPDATE", ROW, paymentId).stream().findFirst();
    }

    /** The payment that confirmed the booking, if it was confirmed by paying. */
    public Optional<Payment> confirmingPayment(long bookingId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payment WHERE booking_id = ? AND confirmed_booking", ROW, bookingId)
                .stream().findFirst();
    }

    public List<Payment> forBooking(long bookingId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payment WHERE booking_id = ? ORDER BY id", ROW, bookingId);
    }

    public void setStatus(long paymentId, PaymentStatus status) {
        jdbc.update("""
                UPDATE payment SET status = ?, updated_at = clock_timestamp(),
                    completed_at = CASE WHEN ? THEN clock_timestamp() ELSE completed_at END
                WHERE id = ?""", status.name(), !status.isOpen(), paymentId);
    }

    public void markConfirmedBooking(long paymentId) {
        jdbc.update("UPDATE payment SET confirmed_booking = true WHERE id = ?", paymentId);
    }

    /** Marks an open payment as checked just now, so the reconciler moves on to others. */
    public void touch(long paymentId) {
        jdbc.update("UPDATE payment SET updated_at = clock_timestamp() WHERE id = ?", paymentId);
    }

    /** Open payments with no news for {@code quietFor}: (payment id, booking id), oldest first. Not locked. */
    public List<long[]> staleOpen(Duration quietFor, int limit) {
        return jdbc.query("""
                SELECT id, booking_id FROM payment
                WHERE status IN ('INITIATED', 'PENDING') AND gateway_session_id IS NOT NULL
                  AND updated_at <= clock_timestamp() - make_interval(secs => ?)
                ORDER BY updated_at LIMIT ?""",
                (rs, n) -> new long[] {rs.getLong(1), rs.getLong(2)}, (double) quietFor.toMillis() / 1000.0, limit);
    }

    /** True the first time an event id is seen; a repeat (duplicate delivery) returns false and changes nothing. */
    public boolean recordEvent(String eventId, UUID sessionId, String status, String payload) {
        return jdbc.update("""
                INSERT INTO payment_callback_event (gateway_event_id, gateway_session_id, status, payload, received_at)
                VALUES (?, ?, ?, ?::jsonb, clock_timestamp()) ON CONFLICT (gateway_event_id) DO NOTHING""",
                eventId, sessionId, status, payload) == 1;
    }

    public void eventOutcome(String eventId, String outcome) {
        jdbc.update("UPDATE payment_callback_event SET outcome = ? WHERE gateway_event_id = ?", outcome, eventId);
    }

    private static Payment map(ResultSet rs, int n) throws SQLException {
        return new Payment(rs.getLong("id"), rs.getObject("public_ref", UUID.class), rs.getLong("booking_id"),
                rs.getLong("user_id"), rs.getBigDecimal("amount"), rs.getString("currency"),
                PaymentStatus.valueOf(rs.getString("status")), rs.getObject("gateway_session_id", UUID.class),
                rs.getBoolean("confirmed_booking"), instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")), instant(rs.getTimestamp("completed_at")));
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
