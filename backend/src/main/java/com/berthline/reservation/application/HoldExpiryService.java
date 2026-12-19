package com.berthline.reservation.application;

import com.berthline.inventory.InventoryApi;
import com.berthline.reservation.domain.Booking;
import com.berthline.reservation.infrastructure.BookingRepository;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Expires bookings whose hold time has passed and frees what they held. Housekeeping only: expired
 * holds already count as free everywhere (database clock), so a late sweep never blocks anyone.
 * Safe to run on several instances at once (FOR UPDATE SKIP LOCKED).
 */
@Service
public class HoldExpiryService {

    static final int BATCH = 200;
    private static final Logger log = LoggerFactory.getLogger(HoldExpiryService.class);

    private final BookingRepository bookings;
    private final BookingService service;
    private final InventoryApi inventory;
    private final TransactionTemplate transactions;

    HoldExpiryService(BookingRepository bookings, BookingService service, InventoryApi inventory,
            TransactionTemplate transactions) {
        this.bookings = bookings;
        this.service = service;
        this.inventory = inventory;
        this.transactions = transactions;
    }

    /** Sweeps in batches until nothing is left; returns how many bookings expired. */
    public int sweep() {
        int total = 0;
        while (true) {
            Integer expired = transactions.execute(tx -> {
                List<Booking> lapsed = bookings.lockLapsed(BATCH);
                Instant now = inventory.databaseNow();
                lapsed.forEach(b -> service.expire(b, "HOLD_EXPIRED", null, now));
                return lapsed.size();
            });
            total += expired;
            if (expired < BATCH) {
                break;
            }
        }
        if (total > 0) {
            log.info("Expired {} booking(s) whose seat holds ran out", total);
        }
        return total;
    }

    @Scheduled(fixedDelayString = "${berthline.booking.sweep-interval:PT15S}")
    void sweepRegularly() {
        sweep();
    }
}
