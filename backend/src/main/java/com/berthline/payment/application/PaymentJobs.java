package com.berthline.payment.application;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** The background work of payments. Only scheduled where scheduling is switched on. */
@Component
class PaymentJobs {

    private final PaymentService payments;
    private final RefundService refunds;

    PaymentJobs(PaymentService payments, RefundService refunds) {
        this.payments = payments;
        this.refunds = refunds;
    }

    @Scheduled(fixedDelayString = "${berthline.payment.reconcile-interval:PT30S}")
    void reconcile() {
        payments.reconcile();
    }

    @Scheduled(fixedDelayString = "${berthline.payment.refund-interval:PT1M}")
    void refunds() {
        refunds.processPending();
    }
}
