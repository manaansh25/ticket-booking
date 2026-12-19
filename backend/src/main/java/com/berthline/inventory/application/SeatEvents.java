package com.berthline.inventory.application;

import com.berthline.inventory.domain.SeatsChanged;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Announces that seats of a run changed. The event is delivered only after the transaction commits
 * (see SeatChangeRelay), so nobody is told about a change that was rolled back.
 */
@Component
class SeatEvents {

    private final ApplicationEventPublisher publisher;
    private final JdbcTemplate jdbc;

    SeatEvents(ApplicationEventPublisher publisher, JdbcTemplate jdbc) {
        this.publisher = publisher;
        this.jdbc = jdbc;
    }

    void seatsChanged(long bookingId) {
        // Read from inventory's own tables: the runs this booking holds places or waiting-list numbers on.
        jdbc.queryForList("""
                SELECT run_id FROM seat_allocation WHERE booking_id = ?
                UNION SELECT run_id FROM waitlist_entry WHERE booking_id = ?""", Long.class, bookingId, bookingId)
                .forEach(runId -> publisher.publishEvent(new SeatsChanged(runId)));
    }
}
