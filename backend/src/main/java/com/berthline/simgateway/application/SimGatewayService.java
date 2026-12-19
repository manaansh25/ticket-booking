package com.berthline.simgateway.application;

import com.berthline.shared.error.ApiException;
import com.berthline.shared.error.CommonError;
import com.berthline.simgateway.SimGatewayApi;
import com.berthline.simgateway.infrastructure.CallbackSender;
import com.berthline.simgateway.infrastructure.GatewayStore;
import com.berthline.simgateway.infrastructure.GatewayStore.Session;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@EnableConfigurationProperties(GatewayProperties.class)
public class SimGatewayService implements SimGatewayApi {

    /** What the person on the checkout page chooses: their "bank's" answer. */
    public enum Outcome { SUCCESS, FAILURE, PENDING, TIMEOUT }

    /** The checkout page's view of a session. */
    public record Checkout(UUID sessionId, String merchantRef, BigDecimal amount, String currency, Status status) {
    }

    private final GatewayStore store;
    private final CallbackSender sender;
    private final GatewayProperties properties;
    private final Clock clock;

    SimGatewayService(GatewayStore store, CallbackSender sender, GatewayProperties properties, Clock clock) {
        this.store = store;
        this.sender = sender;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID createSession(String merchantRef, BigDecimal amount, String callbackUrl) {
        UUID id = UUID.randomUUID();
        store.create(id, merchantRef, amount, callbackUrl);
        return id;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Status status(UUID sessionId) {
        Session session = find(sessionId);
        if (session.status() == Status.CREATED
                && session.createdAt().toInstant().plus(properties.sessionTimeout()).isBefore(clock.instant())) {
            store.finish(sessionId, Status.TIMED_OUT); // nobody completed checkout in time
            return Status.TIMED_OUT;
        }
        return session.status();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID refund(UUID sessionId, String merchantRefundRef, BigDecimal amount) {
        Session session = store.lock(sessionId)
                .orElseThrow(() -> new ApiException(CommonError.NOT_FOUND, "No such payment session."));
        var earlier = store.refundByMerchantRef(merchantRefundRef);
        if (earlier.isPresent()) {
            return earlier.get(); // a retried refund request: already paid out
        }
        if (session.status() != Status.SUCCESS) {
            throw new ApiException(CommonError.CONFLICT, "Only a successful payment can be refunded.");
        }
        if (store.refunded(sessionId).add(amount).compareTo(session.amount()) > 0) {
            throw new ApiException(CommonError.CONFLICT, "Refunds would exceed the amount paid.");
        }
        UUID refundId = UUID.randomUUID();
        store.recordRefund(refundId, merchantRefundRef, sessionId, amount);
        return refundId;
    }

    @Transactional(readOnly = true)
    public Checkout checkout(UUID sessionId) {
        Session s = find(sessionId);
        return new Checkout(s.id(), s.merchantRef(), s.amount(), s.currency(), s.status());
    }

    /**
     * Applies the chosen outcome and reports it to the merchant. {@code copies} &gt; 1 sends duplicate
     * callbacks; {@code deliver} false loses the callback (the merchant must reconcile). TIMEOUT never calls back.
     */
    @Transactional
    public Checkout complete(UUID sessionId, Outcome outcome, int copies, long delayMs, boolean deliver) {
        Session session = find(sessionId);
        Status next = switch (outcome) {
            case SUCCESS -> Status.SUCCESS;
            case FAILURE -> Status.FAILED;
            case PENDING -> Status.PENDING;
            case TIMEOUT -> Status.TIMED_OUT;
        };
        if (outcome == Outcome.PENDING ? !store.finish(sessionId, Status.PENDING) && session.status() != Status.PENDING
                : !store.finish(sessionId, next)) {
            throw new ApiException(CommonError.CONFLICT, "This payment session is already " + session.status().name().toLowerCase() + ".");
        }
        if (deliver && outcome != Outcome.TIMEOUT) {
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("eventId", "evt_" + UUID.randomUUID());
            event.put("sessionId", sessionId.toString());
            event.put("merchantRef", session.merchantRef());
            event.put("status", next.name());
            event.put("amount", session.amount().toPlainString());
            event.put("occurredAt", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).toString());
            int n = Math.max(1, copies);
            // Only once the gateway's own record is committed, as a real gateway would.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sender.send(session.callbackUrl(), event, n, delayMs);
                }
            });
        }
        return checkout(sessionId);
    }

    private Session find(UUID sessionId) {
        return store.find(sessionId)
                .orElseThrow(() -> new ApiException(CommonError.NOT_FOUND, "No such payment session."));
    }
}
