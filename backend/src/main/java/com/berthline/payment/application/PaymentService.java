package com.berthline.payment.application;

import com.berthline.payment.domain.PaymentError;
import com.berthline.payment.domain.PaymentStatus;
import com.berthline.payment.infrastructure.PaymentStore;
import com.berthline.payment.infrastructure.PaymentStore.Payment;
import com.berthline.payment.infrastructure.RefundStore;
import com.berthline.reservation.ReservationApi;
import com.berthline.reservation.ReservationApi.ConfirmResult;
import com.berthline.reservation.ReservationApi.PaymentTarget;
import com.berthline.shared.error.ApiException;
import com.berthline.shared.error.CommonError;
import com.berthline.shared.idempotency.IdempotencyService;
import com.berthline.shared.idempotency.IdempotencyService.StoredResponse;
import com.berthline.simgateway.CallbackSignature;
import com.berthline.simgateway.SimGatewayApi;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Starts payments, applies what the gateway reports (by signed callback or by asking it), and finds
 * payments whose news never arrived. Whatever order and however often the gateway's answers arrive,
 * a booking is confirmed at most once, and money taken for a booking that could not be confirmed is
 * refunded exactly once.
 */
@Service
@EnableConfigurationProperties(PaymentProperties.class)
public class PaymentService {

    /** A fresh result, or the stored response of an earlier request with the same key. */
    public record InitiateResult(PaymentView payment, StoredResponse replay) {
    }

    static final String INITIATE = "INITIATE_PAYMENT";
    private static final int RECONCILE_BATCH = 100;
    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentStore payments;
    private final RefundStore refunds;
    private final ReservationApi reservations;
    private final SimGatewayApi gateway;
    private final IdempotencyService idempotency;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;
    private final PaymentProperties properties;
    private final JsonMapper json;
    private final Environment environment;
    private final Clock clock;

    PaymentService(PaymentStore payments, RefundStore refunds, ReservationApi reservations, SimGatewayApi gateway,
            IdempotencyService idempotency, TransactionTemplate transactions, ApplicationEventPublisher events,
            PaymentProperties properties, JsonMapper json, Environment environment, Clock clock) {
        this.payments = payments;
        this.refunds = refunds;
        this.reservations = reservations;
        this.gateway = gateway;
        this.idempotency = idempotency;
        this.transactions = transactions;
        this.events = events;
        this.properties = properties;
        this.json = json;
        this.environment = environment;
        this.clock = clock;
    }

    // ---- starting a payment ----------------------------------------------------------------------

    /**
     * Readies the booking (PAYMENT_PENDING, hold extended once) and opens a gateway session for it. While a
     * payment for the booking is still open, the same payment is returned rather than a second one.
     */
    public InitiateResult initiate(long userId, UUID bookingRef, String idempotencyKey) {
        IdempotencyService.requireValidKey(idempotencyKey);
        String hash = idempotency.hash(Map.of("bookingRef", bookingRef.toString()));
        return transactions.execute(tx -> {
            Optional<StoredResponse> stored = idempotency.claim(userId, INITIATE, idempotencyKey, hash);
            if (stored.isPresent()) {
                return new InitiateResult(null, stored.get());
            }
            PaymentTarget target = reservations.startPayment(userId, bookingRef, properties.holdGrace());
            Payment payment = payments.openForBooking(target.bookingId()).orElseGet(() -> open(target));
            PaymentView view = view(payment, target.bookingRef(), target.holdExpiresAt());
            idempotency.complete(userId, INITIATE, idempotencyKey, 201, view);
            return new InitiateResult(view, null);
        });
    }

    private Payment open(PaymentTarget target) {
        UUID ref = UUID.randomUUID();
        long id = payments.insert(ref, target.bookingId(), target.userId(), target.amount());
        UUID session = gateway.createSession(ref.toString(), target.amount(), callbackUrl());
        payments.attachSession(id, session);
        return payments.lock(id).orElseThrow();
    }

    private String callbackUrl() {
        String base = properties.callbackBaseUrl();
        if (base == null || base.isBlank()) {
            String port = environment.getProperty("local.server.port", environment.getProperty("server.port", "8080"));
            base = "http://localhost:" + port;
        }
        return base.replaceAll("/+$", "") + "/api/v1/payments/callback";
    }

    // ---- the gateway's callback ------------------------------------------------------------------

    /**
     * Checks the signature and freshness first; nothing unsigned is even parsed. A repeated event id is
     * acknowledged and ignored. Returns what was done, for the response and the event log.
     */
    public String handleCallback(String body, String timestampHeader, String signatureHeader) {
        long timestamp;
        try {
            timestamp = Long.parseLong(timestampHeader == null ? "" : timestampHeader.strip());
        } catch (NumberFormatException ex) {
            throw invalidSignature();
        }
        long skew = Math.abs(clock.instant().getEpochSecond() - timestamp);
        if (skew > properties.callbackTolerance().toSeconds()
                || !CallbackSignature.matches(properties.callbackSecret(), timestamp, body, signatureHeader)) {
            throw invalidSignature();
        }
        JsonNode event;
        UUID sessionId;
        SimGatewayApi.Status status;
        String eventId;
        try {
            event = json.readTree(body);
            eventId = event.path("eventId").asString("");
            sessionId = UUID.fromString(event.path("sessionId").asString(""));
            status = SimGatewayApi.Status.valueOf(event.path("status").asString(""));
        } catch (RuntimeException ex) {
            throw new ApiException(PaymentError.MALFORMED_CALLBACK, "The callback body is not a payment event.");
        }
        if (eventId.isBlank() || eventId.length() > 80) {
            throw new ApiException(PaymentError.MALFORMED_CALLBACK, "The callback has no usable event id.");
        }
        return transactions.execute(tx -> {
            if (!payments.recordEvent(eventId, sessionId, status.name(), body)) {
                return "DUPLICATE";
            }
            String outcome = payments.bySession(sessionId)
                    .map(p -> {
                        reservations.lock(p.bookingId());   // lock order: booking, then payment
                        return apply(payments.lock(p.id()).orElseThrow(), status);
                    })
                    .orElse("UNKNOWN_SESSION");
            payments.eventOutcome(eventId, outcome);
            return outcome;
        });
    }

    private static ApiException invalidSignature() {
        return new ApiException(PaymentError.INVALID_SIGNATURE, "The callback is not signed by the gateway, or is too old.");
    }

    /** Applies the gateway's word on a payment whose booking and row are both locked by this transaction. */
    private String apply(Payment payment, SimGatewayApi.Status status) {
        return switch (status) {
            case SUCCESS -> succeeded(payment);
            case FAILED -> {
                if (!payment.status().isOpen()) {
                    yield "IGNORED_" + payment.status();
                }
                payments.setStatus(payment.id(), PaymentStatus.FAILED);
                reservations.paymentFailed(payment.bookingId(), false);
                yield "FAILED";
            }
            case TIMED_OUT -> {
                if (!payment.status().isOpen()) {
                    yield "IGNORED_" + payment.status();
                }
                payments.setStatus(payment.id(), PaymentStatus.TIMED_OUT);
                reservations.paymentFailed(payment.bookingId(), true);
                yield "TIMED_OUT";
            }
            case PENDING -> {
                if (payment.status() == PaymentStatus.INITIATED) {
                    payments.setStatus(payment.id(), PaymentStatus.PENDING);
                    yield "PENDING";
                }
                payments.touch(payment.id());
                yield "NO_CHANGE";
            }
            case CREATED -> {
                payments.touch(payment.id());
                yield "NO_CHANGE";
            }
        };
    }

    /** Money was taken. Confirm the booking if its seats are still held; otherwise pay the money back. */
    private String succeeded(Payment payment) {
        if (payment.status() == PaymentStatus.SUCCESS) {
            return "ALREADY_APPLIED";
        }
        payments.setStatus(payment.id(), PaymentStatus.SUCCESS);
        if (reservations.confirmPaid(payment.bookingId()) == ConfirmResult.CONFIRMED) {
            payments.markConfirmedBooking(payment.id());
            return "CONFIRMED";
        }
        if (refunds.createLatePaymentRefund(payment.bookingId(), payment.id(), payment.amount())) {
            events.publishEvent(new RefundQueued(payment.bookingId()));
        }
        log.info("Payment {} succeeded after its booking could no longer be confirmed; refund queued", payment.publicRef());
        return "REFUND_QUEUED";
    }

    // ---- reconciliation --------------------------------------------------------------------------

    /**
     * Asks the gateway about open payments that have had no news for a while (lost or delayed callbacks,
     * abandoned checkouts) and applies the answer. Returns how many payments reached a final state.
     */
    public int reconcile() {
        List<long[]> stale = transactions.execute(tx -> payments.staleOpen(properties.reconcileAfter(), RECONCILE_BATCH));
        int finished = 0;
        for (long[] row : stale) {
            try {
                Boolean done = transactions.execute(tx -> {
                    reservations.lock(row[1]);
                    Payment payment = payments.lock(row[0]).orElseThrow();
                    if (!payment.status().isOpen()) {
                        return false; // a callback got there first
                    }
                    String outcome = apply(payment, gateway.status(payment.gatewaySessionId()));
                    return !"NO_CHANGE".equals(outcome) && !"PENDING".equals(outcome);
                });
                finished += Boolean.TRUE.equals(done) ? 1 : 0;
            } catch (RuntimeException ex) {
                log.warn("Could not reconcile payment {}: {}", row[0], ex.getMessage());
            }
        }
        if (finished > 0) {
            log.info("Reconciled {} payment(s) with the gateway", finished);
        }
        return finished;
    }

    // ---- reading ---------------------------------------------------------------------------------

    /** Someone else's booking is reported as not found. */
    public PaymentView.History history(long userId, UUID bookingRef) {
        return transactions.execute(tx -> {
            long bookingId = reservations.ownedBookingId(userId, bookingRef)
                    .orElseThrow(() -> new ApiException(CommonError.NOT_FOUND, "No such booking."));
            List<PaymentView> list = payments.forBooking(bookingId).stream().map(p -> view(p, bookingRef, null)).toList();
            List<PaymentView.RefundView> refundViews = refunds.forBooking(bookingId).stream()
                    .map(r -> new PaymentView.RefundView(r.publicRef(), r.reason(), r.status(), r.amount(), r.attempts(),
                            r.createdAt(), r.processedAt()))
                    .toList();
            return new PaymentView.History(bookingRef, list, refundViews);
        });
    }

    private static PaymentView view(Payment p, UUID bookingRef, Instant holdExpiresAt) {
        return new PaymentView(p.publicRef(), bookingRef, p.status().name(), p.amount(), p.currency(), p.gatewaySessionId(),
                p.gatewaySessionId() == null ? null : "/pay/" + p.gatewaySessionId(), holdExpiresAt, p.createdAt(),
                p.completedAt());
    }
}
