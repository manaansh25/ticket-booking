package com.berthline.reservation.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Cancellations and the charge worked out for each cancelled passenger. Append-only. */
@Component
public class CancellationStore {

    public record PassengerLine(long bookingPassengerId, int ordinal, String statusBefore, BigDecimal fare,
            BigDecimal charge, BigDecimal refund, String rule) {
    }

    public record Cancellation(long id, UUID publicRef, Instant createdAt, BigDecimal hoursBeforeDeparture,
            BigDecimal fareTotal, BigDecimal chargeTotal, BigDecimal refundTotal, List<PassengerLine> passengers) {
    }

    private final JdbcTemplate jdbc;

    CancellationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(UUID publicRef, long bookingId, Long requestedBy, BigDecimal hoursBefore, BigDecimal fareTotal,
            BigDecimal chargeTotal, BigDecimal refundTotal, Instant at, List<PassengerLine> lines) {
        long id = jdbc.queryForObject("""
                INSERT INTO cancellation (public_ref, booking_id, requested_by, hours_before_departure, fare_total,
                    charge_total, refund_total, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""", Long.class,
                publicRef, bookingId, requestedBy, hoursBefore, fareTotal, chargeTotal, refundTotal,
                OffsetDateTime.ofInstant(at, ZoneOffset.UTC));
        for (PassengerLine l : lines) {
            jdbc.update("""
                    INSERT INTO cancellation_passenger (cancellation_id, booking_passenger_id, status_before, fare, charge,
                        refund, rule)
                    VALUES (?, ?, ?, ?, ?, ?, ?)""",
                    id, l.bookingPassengerId(), l.statusBefore(), l.fare(), l.charge(), l.refund(), l.rule());
        }
        return id;
    }

    public List<Cancellation> forBooking(long bookingId) {
        Map<Long, List<PassengerLine>> lines = new LinkedHashMap<>();
        jdbc.query("""
                SELECT cp.cancellation_id, cp.booking_passenger_id, bp.ordinal, cp.status_before, cp.fare, cp.charge,
                       cp.refund, cp.rule
                FROM cancellation_passenger cp
                JOIN cancellation c ON c.id = cp.cancellation_id
                JOIN booking_passenger bp ON bp.id = cp.booking_passenger_id
                WHERE c.booking_id = ? ORDER BY bp.ordinal""", rs -> {
            lines.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new PassengerLine(rs.getLong(2), rs.getInt(3),
                    rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getString(8)));
        }, bookingId);
        return jdbc.query("""
                SELECT id, public_ref, created_at, hours_before_departure, fare_total, charge_total, refund_total
                FROM cancellation WHERE booking_id = ? ORDER BY created_at, id""",
                (rs, n) -> new Cancellation(rs.getLong(1), rs.getObject(2, UUID.class),
                        rs.getObject(3, OffsetDateTime.class).toInstant(), rs.getBigDecimal(4), rs.getBigDecimal(5),
                        rs.getBigDecimal(6), rs.getBigDecimal(7), lines.getOrDefault(rs.getLong(1), List.of())),
                bookingId);
    }
}
