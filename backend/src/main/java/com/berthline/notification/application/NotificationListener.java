package com.berthline.notification.application;

import com.berthline.auth.AccountApi;
import com.berthline.notification.infrastructure.NotificationStore;
import com.berthline.payment.PaymentEvents.RefundProcessed;
import com.berthline.reservation.BookingEvents.BookingCancelled;
import com.berthline.reservation.BookingEvents.BookingConfirmed;
import com.berthline.reservation.BookingEvents.PassengerPromoted;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Turns booking and payment events into notifications, in the transaction that raised them. */
@Component
class NotificationListener {

    private static final Logger log = LoggerFactory.getLogger(NotificationListener.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final String SIGN_OFF = "\n\nBerthline is a simulation: no real ticket or payment is involved.";

    private final NotificationStore store;
    private final AccountApi accounts;

    NotificationListener(NotificationStore store, AccountApi accounts) {
        this.store = store;
        this.accounts = accounts;
    }

    @EventListener
    void on(BookingConfirmed e) {
        notify(e.userId(), "BOOKING_CONFIRMED", "Booking confirmed - PNR " + e.pnr(),
                "Your booking on " + e.trainNumber() + " " + e.trainName() + " from " + e.fromCode() + " to " + e.toCode()
                        + " on " + e.journeyDate().format(DAY) + " is confirmed. PNR " + e.pnr() + ".",
                e.bookingRef());
    }

    @EventListener
    void on(BookingCancelled e) {
        String what = e.wholeBooking() ? "Your booking (PNR " + e.pnr() + ") is cancelled."
                : e.passengersCancelled() + " passenger(s) of PNR " + e.pnr() + " cancelled.";
        String money = e.refundAmount().signum() > 0
                ? " Refund of Rs. " + e.refundAmount().toPlainString() + " is on its way (simulated)."
                : " No refund is due under the cancellation rules (simulated).";
        notify(e.userId(), e.wholeBooking() ? "BOOKING_CANCELLED" : "PASSENGERS_CANCELLED",
                e.wholeBooking() ? "Booking cancelled - PNR " + e.pnr() : "Passengers cancelled - PNR " + e.pnr(),
                what + money, e.bookingRef());
    }

    @EventListener
    void on(PassengerPromoted e) {
        notify(e.userId(), "PASSENGER_PROMOTED", "Status upgraded - PNR " + e.pnr(),
                "Passenger " + e.passengerOrdinal() + " moved from " + e.fromStatus() + " to " + e.toStatus() + ": "
                        + e.coachCode() + "/" + e.seatNo() + ".",
                e.bookingRef());
    }

    @EventListener
    void on(RefundProcessed e) {
        String why = "CANCELLATION".equals(e.reason()) ? "your cancellation" : "a payment that arrived after the seat hold ended";
        notify(e.userId(), "REFUND_PROCESSED", "Refund processed - Rs. " + e.amount().toPlainString(),
                "Rs. " + e.amount().toPlainString() + " for " + why + " was returned through the simulated gateway.", null);
    }

    private void notify(long userId, String kind, String title, String body, UUID bookingRef) {
        long id = store.insert(userId, kind, title, body, bookingRef);
        accounts.email(userId).ifPresent(to -> {
            store.logEmail(id, to, title, body + SIGN_OFF);
            log.info("Simulated email {} logged (notification {})", kind, id);
        });
    }
}
