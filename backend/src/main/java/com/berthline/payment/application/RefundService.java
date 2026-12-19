package com.berthline.payment.application;

import com.berthline.payment.PaymentEvents;
import com.berthline.payment.infrastructure.RefundStore;
import com.berthline.payment.infrastructure.RefundStore.PendingRefund;
import org.springframework.context.ApplicationEventPublisher;
import com.berthline.simgateway.SimGatewayApi;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Pays out pending refunds through the gateway. Each refund carries its own reference to the gateway,
 * so a refund retried after an unclear failure is never paid twice. Runs right after a refund is queued
 * and on a schedule; safe on several instances (FOR UPDATE SKIP LOCKED).
 */
@Service
public class RefundService {

    private static final int BATCH = 50;
    private static final Logger log = LoggerFactory.getLogger(RefundService.class);

    private final RefundStore refunds;
    private final SimGatewayApi gateway;
    private final PaymentProperties properties;
    private final TransactionTemplate ownTransaction;
    private final ApplicationEventPublisher events;

    RefundService(RefundStore refunds, SimGatewayApi gateway, PaymentProperties properties, PlatformTransactionManager tm,
            ApplicationEventPublisher events) {
        this.events = events;
        this.refunds = refunds;
        this.gateway = gateway;
        this.properties = properties;
        this.ownTransaction = new TransactionTemplate(tm);
        // Also called after another transaction committed, so it must never join that one.
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** One pass over pending refunds; returns how many were paid out. Failed ones are retried next pass. */
    public int processPending() {
        Integer paid = ownTransaction.execute(tx -> {
            List<PendingRefund> pending = refunds.lockPending(BATCH);
            int ok = 0;
            for (PendingRefund r : pending) {
                try {
                    UUID gatewayRefund = gateway.refund(r.sessionId(), r.publicRef().toString(), r.amount());
                    refunds.processed(r.id(), gatewayRefund);
                    events.publishEvent(new PaymentEvents.RefundProcessed(r.bookingId(), r.userId(), r.publicRef(),
                            r.amount(), r.reason()));
                    ok++;
                } catch (RuntimeException ex) {
                    refunds.attemptFailed(r.id(), properties.refundMaxAttempts());
                    log.warn("Refund {} failed (attempt {}): {}", r.publicRef(), r.attempts() + 1, ex.getMessage());
                }
            }
            return ok;
        });
        return paid == null ? 0 : paid;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onRefundQueued(RefundQueued event) {
        try {
            processPending();
        } catch (RuntimeException ex) {
            log.warn("Refunds will be retried by the scheduled job: {}", ex.getMessage());
        }
    }
}
