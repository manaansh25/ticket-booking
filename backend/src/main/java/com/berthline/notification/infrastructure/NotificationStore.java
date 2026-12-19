package com.berthline.notification.infrastructure;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class NotificationStore {

    public record Notification(long id, String kind, String title, String body, UUID bookingRef, Instant createdAt,
            Instant readAt) {
    }

    private final JdbcTemplate jdbc;

    NotificationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(long userId, String kind, String title, String body, UUID bookingRef) {
        return jdbc.queryForObject("""
                INSERT INTO notification (user_id, kind, title, body, booking_ref, created_at)
                VALUES (?, ?, ?, ?, ?, clock_timestamp()) RETURNING id""", Long.class, userId, kind, title, body, bookingRef);
    }

    /** The SIMULATED email: recorded, never sent. */
    public void logEmail(long notificationId, String to, String subject, String body) {
        jdbc.update("""
                INSERT INTO email_log (notification_id, to_address, subject, body, created_at)
                VALUES (?, ?, ?, ?, clock_timestamp())""", notificationId, to, subject, body);
    }

    public List<Notification> page(long userId, int page, int size) {
        return jdbc.query("""
                SELECT id, kind, title, body, booking_ref, created_at, read_at FROM notification
                WHERE user_id = ? ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?""",
                (rs, n) -> new Notification(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, UUID.class), rs.getObject(6, OffsetDateTime.class).toInstant(),
                        rs.getObject(7, OffsetDateTime.class) == null ? null : rs.getObject(7, OffsetDateTime.class).toInstant()),
                userId, size, (long) page * size);
    }

    public long count(long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM notification WHERE user_id = ?", Long.class, userId);
    }

    public long unread(long userId) {
        return jdbc.queryForObject("SELECT count(*) FROM notification WHERE user_id = ? AND read_at IS NULL", Long.class, userId);
    }

    /** Only the owner's own notification; returns whether one was found. */
    public boolean markRead(long userId, long id) {
        return jdbc.update("""
                UPDATE notification SET read_at = coalesce(read_at, clock_timestamp()) WHERE id = ? AND user_id = ?""",
                id, userId) == 1;
    }

    public int markAllRead(long userId) {
        return jdbc.update("UPDATE notification SET read_at = clock_timestamp() WHERE user_id = ? AND read_at IS NULL", userId);
    }
}
