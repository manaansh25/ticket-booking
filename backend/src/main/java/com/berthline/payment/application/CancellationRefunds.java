package com.berthline.payment.application;

import com.berthline.payment.infrastructure.PaymentStore;
import com.berthline.payment.infrastructure.RefundStore;
import com.berthline.reservation.BookingEvents.BookingCancelled;
import java.math.BigDecimal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Queues the refund of a cancellation in the cancellation's own transaction, so a cancellation never
 * commits without its refund (or the other way round). The money is sent after commit.
 */
@Component
class CancellationRefunds {

    private static final Logger log = LoggerFactory.getLogger(CancellationRefunds.class);

    private final PaymentStore payments;
    private final RefundStore refunds;
    private final ApplicationEventPublisher events;

    CancellationRefunds(PaymentStore payments, RefundStore refunds, ApplicationEventPublisher events) {
        this.payments = payments;
        this.refunds = refunds;
        this.events = events;
    }

    @EventListener
    void onCancelled(BookingCancelled event) {
        if (event.refundAmount().compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        payments.confirmingPayment(event.bookingId()).ifPresentOrElse(payment -> {
            if (refunds.createCancellationRefund(event.bookingId(), payment.id(), event.cancellationId(), event.refundAmount())) {
                events.publishEvent(new RefundQueued(event.bookingId()));
            }
        }, () -> log.info("Booking {} was confirmed without a payment (simulated confirmation); nothing to refund",
                event.bookingRef()));
    }
}
