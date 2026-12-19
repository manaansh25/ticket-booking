package com.berthline.payment;

import static com.berthline.reservation.BookingTestSupport.json;
import static com.berthline.reservation.BookingTestSupport.passenger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.berthline.TestcontainersConfiguration;
import com.berthline.inventory.InventoryFixture;
import com.berthline.payment.application.PaymentService;
import com.berthline.reservation.BookingTestSupport;
import com.berthline.reservation.application.HoldExpiryService;
import com.berthline.simgateway.CallbackSignature;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Payment end to end through the SIMULATED gateway, whose callbacks travel over real HTTP to this
 * server (hence a real port): success, failure, duplicates, forged and stale callbacks, a payment that
 * arrives after the hold ran out (refunded), lost callbacks and abandoned checkouts (reconciled).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PaymentFlowTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PaymentService payments;

    @Autowired
    HoldExpiryService sweeper;

    @Value("${berthline.gateway.secret}")
    String gatewaySecret;

    private BookingTestSupport t;
    private RequestPostProcessor asha;

    @BeforeEach
    void setUp() {
        InventoryFixture fx = InventoryFixture.largeSleeper(jdbc, LocalDate.of(2027, 5, 10));
        t = new BookingTestSupport(mvc, jdbc, fx);
        asha = t.newUser();
    }

    // ---- the happy and unhappy paths -----------------------------------------------------------

    @Test
    void aSuccessfulPaymentConfirmsTheBooking() throws Exception {
        String ref = heldBooking(asha, 1);
        MockHttpServletResponse started = pay(asha, ref, key());
        assertThat(started.getStatus()).isEqualTo(201);
        assertThat((String) json(started, "$.status")).isEqualTo("INITIATED");
        assertThat(bookingStatus(ref)).isEqualTo("PAYMENT_PENDING");
        // Starting payment extended the hold to at least the grace period (3 minutes) from now.
        assertThat(holdSecondsLeft(ref)).isGreaterThan(170);

        outcome(json(started, "$.gatewaySessionId"), "{\"outcome\":\"SUCCESS\"}");

        await(() -> "CONFIRMED".equals(bookingStatus(ref)));
        assertThat(paymentStatus(ref)).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT confirmed_booking FROM payment WHERE booking_id = " + bookingId(ref),
                Boolean.class)).isTrue();
        assertThat(allocations(ref, "CONFIRMED")).isEqualTo(1);
        MockHttpServletResponse history = t.send(get("/api/v1/bookings/" + ref + "/payments").with(asha));
        assertThat((String) json(history, "$.payments[0].status")).isEqualTo("SUCCESS");
        assertThat((List<?>) json(history, "$.refunds")).isEmpty();
    }

    @Test
    void aFailedPaymentGivesTheSeatsBack() throws Exception {
        String ref = heldBooking(asha, 2);
        String session = json(pay(asha, ref, key()), "$.gatewaySessionId");

        outcome(session, "{\"outcome\":\"FAILURE\"}");

        await(() -> "PAYMENT_FAILED".equals(bookingStatus(ref)));
        assertThat(paymentStatus(ref)).isEqualTo("FAILED");
        assertThat(allocations(ref, "HELD") + allocations(ref, "CONFIRMED")).isZero();
    }

    @Test
    void pendingThenSuccessConfirms() throws Exception {
        String ref = heldBooking(asha, 3);
        String session = json(pay(asha, ref, key()), "$.gatewaySessionId");

        outcome(session, "{\"outcome\":\"PENDING\"}");
        await(() -> "PENDING".equals(paymentStatus(ref)));
        assertThat(bookingStatus(ref)).isEqualTo("PAYMENT_PENDING");

        outcome(session, "{\"outcome\":\"SUCCESS\"}");
        await(() -> "CONFIRMED".equals(bookingStatus(ref)));
    }

    // ---- duplicates and forgeries --------------------------------------------------------------

    @Test
    void duplicateDeliveriesAreAppliedOnce() throws Exception {
        String ref = heldBooking(asha, 4);
        String session = json(pay(asha, ref, key()), "$.gatewaySessionId");

        outcome(session, "{\"outcome\":\"SUCCESS\",\"copies\":5}");

        await(() -> "CONFIRMED".equals(bookingStatus(ref)));
        Thread.sleep(500); // let the remaining copies arrive
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_callback_event WHERE gateway_session_id = ?::uuid",
                Integer.class, session)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM booking_status_history WHERE booking_id = ? AND to_status = 'CONFIRMED'""",
                Integer.class, bookingId(ref))).isEqualTo(1);
    }

    @Test
    void tenIdenticalCallbacksAtOnceConfirmOnce() throws Exception {
        String ref = heldBooking(asha, 5);
        String session = json(pay(asha, ref, key()), "$.gatewaySessionId");
        outcome(session, "{\"outcome\":\"SUCCESS\",\"deliverCallback\":false}");
        String body = event("evt_" + UUID.randomUUID(), session, "SUCCESS");

        List<String> results = BookingTestSupport.inParallel(10, i -> json(callback(body, gatewaySecret, now()), "$.result"));

        assertThat(results).filteredOn("CONFIRMED"::equals).hasSize(1);
        assertThat(results).filteredOn("DUPLICATE"::equals).hasSize(9);
        assertThat(bookingStatus(ref)).isEqualTo("CONFIRMED");
        assertThat(allocations(ref, "CONFIRMED")).isEqualTo(1);
    }

    @Test
    void forgedTamperedOrStaleCallbacksAreRefused() throws Exception {
        String ref = heldBooking(asha, 6);
        String session = json(pay(asha, ref, key()), "$.gatewaySessionId");
        String body = event("evt_" + UUID.randomUUID(), session, "SUCCESS");
        long now = now();

        MockHttpServletResponse forged = callback(body, "someone-elses-key-0123456789-abcdefghijkl", now);
        assertThat(forged.getStatus()).isEqualTo(401);
        assertThat((String) json(forged, "$.code")).isEqualTo("INVALID_SIGNATURE");

        String signedForOther = CallbackSignature.sign(gatewaySecret, now, body);
        assertThat(t.send(post("/api/v1/payments/callback").contentType(MediaType.APPLICATION_JSON)
                .header(CallbackSignature.TIMESTAMP_HEADER, now).header(CallbackSignature.SIGNATURE_HEADER, signedForOther)
                .content(body.replace("SUCCESS", "FAILED"))).getStatus()).isEqualTo(401);

        assertThat(callback(body, gatewaySecret, now - 3600).getStatus()).isEqualTo(401);       // replayed an hour later
        assertThat(t.send(post("/api/v1/payments/callback").contentType(MediaType.APPLICATION_JSON).content(body))
                .getStatus()).isEqualTo(401);                                                     // unsigned

        assertThat(bookingStatus(ref)).isEqualTo("PAYMENT_PENDING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_callback_event WHERE gateway_session_id = ?::uuid",
                Integer.class, session)).isZero();
    }

    // ---- payment after expiry, lost callbacks, abandoned checkouts -----------------------------

    @Test
    void moneyTakenAfterTheHoldRanOutIsRefundedOnce() throws Exception {
        String ref = heldBooking(asha, 13); // (seat 7 is an RAC side berth)
        String session = json(pay(asha, ref, key()), "$.gatewaySessionId");
        t.lapse(ref);
        sweeper.sweep();
        assertThat(bookingStatus(ref)).isEqualTo("EXPIRED");

        outcome(session, "{\"outcome\":\"SUCCESS\",\"copies\":3}");

        await(() -> "PROCESSED".equals(refundStatus(ref)));
        Thread.sleep(300);
        assertThat(bookingStatus(ref)).isEqualTo("EXPIRED");
        assertThat(paymentStatus(ref)).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refund WHERE booking_id = ?", Integer.class, bookingId(ref)))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM gateway_refund WHERE session_id = ?::uuid", Integer.class, session))
                .isEqualTo(1);
        MockHttpServletResponse history = t.send(get("/api/v1/bookings/" + ref + "/payments").with(asha));
        assertThat((String) json(history, "$.refunds[0].reason")).isEqualTo("PAYMENT_AFTER_EXPIRY");
        assertThat((String) json(history, "$.refunds[0].status")).isEqualTo("PROCESSED");
    }

    @Test
    void aLostCallbackIsCaughtByReconciliation() throws Exception {
        String ref = heldBooking(asha, 8);
        String session = json(pay(asha, ref, key()), "$.gatewaySessionId");
        outcome(session, "{\"outcome\":\"SUCCESS\",\"deliverCallback\":false}");
        Thread.sleep(300);
        assertThat(bookingStatus(ref)).isEqualTo("PAYMENT_PENDING");

        payments.reconcile();

        assertThat(bookingStatus(ref)).isEqualTo("CONFIRMED");
        assertThat(paymentStatus(ref)).isEqualTo("SUCCESS");
    }

    @Test
    void anAbandonedCheckoutTimesOutAndFreesTheSeats() throws Exception {
        String ref = heldBooking(asha, 9);
        String session = json(pay(asha, ref, key()), "$.gatewaySessionId");
        outcome(session, "{\"outcome\":\"TIMEOUT\"}");

        payments.reconcile();

        assertThat(paymentStatus(ref)).isEqualTo("TIMED_OUT");
        assertThat(bookingStatus(ref)).isEqualTo("EXPIRED");
        assertThat(allocations(ref, "HELD") + allocations(ref, "CONFIRMED")).isZero();
    }

    // ---- starting payment ----------------------------------------------------------------------

    @Test
    void startingPaymentIsIdempotentAndReusesTheOpenPayment() throws Exception {
        String ref = heldBooking(asha, 10);
        String key = key();
        MockHttpServletResponse first = pay(asha, ref, key);
        MockHttpServletResponse replay = pay(asha, ref, key);
        MockHttpServletResponse again = pay(asha, ref, key());

        assertThat(replay.getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat((String) json(replay, "$.paymentRef")).isEqualTo(json(first, "$.paymentRef"));
        assertThat((String) json(again, "$.paymentRef")).isEqualTo(json(first, "$.paymentRef"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment WHERE booking_id = ?", Integer.class, bookingId(ref)))
                .isEqualTo(1);
    }

    @Test
    void onlyTheOwnerCanPayAndOnlyWhileSeatsAreHeld() throws Exception {
        String ref = heldBooking(asha, 11);
        RequestPostProcessor ravi = t.newUser();
        assertThat(pay(ravi, ref, key()).getStatus()).isEqualTo(404);
        assertThat(t.send(get("/api/v1/bookings/" + ref + "/payments").with(ravi)).getStatus()).isEqualTo(404);
        assertThat(t.send(post("/api/v1/bookings/" + ref + "/payments").with(asha)).getStatus()).isEqualTo(400); // no key

        String session = json(pay(asha, ref, key()), "$.gatewaySessionId");
        outcome(session, "{\"outcome\":\"SUCCESS\"}");
        await(() -> "CONFIRMED".equals(bookingStatus(ref)));
        MockHttpServletResponse paid = pay(asha, ref, key());
        assertThat(paid.getStatus()).isEqualTo(409);
        assertThat((String) json(paid, "$.code")).isEqualTo("BOOKING_NOT_PAYABLE");

        String lapsed = heldBooking(asha, 12);
        t.lapse(lapsed);
        MockHttpServletResponse late = pay(asha, lapsed, key());
        assertThat(late.getStatus()).isEqualTo(409);
        assertThat((String) json(late, "$.code")).isEqualTo("HOLD_EXPIRED");
    }

    // ---- cancellation refunds ------------------------------------------------------------------

    @Test
    void cancellingAPaidBookingRefundsThroughTheGateway() throws Exception {
        String ref = heldBooking(asha, 13);
        String session = json(pay(asha, ref, key()), "$.gatewaySessionId");
        outcome(session, "{\"outcome\":\"SUCCESS\"}");
        await(() -> "CONFIRMED".equals(bookingStatus(ref)));

        MockHttpServletResponse cancelled = t.send(post("/api/v1/bookings/" + ref + "/cancellations").with(asha)
                .header("Idempotency-Key", key()).contentType(MediaType.APPLICATION_JSON).content("{}"));
        assertThat(cancelled.getStatus()).as(cancelled.getContentAsString()).isEqualTo(201);
        java.math.BigDecimal refund = new java.math.BigDecimal(json(cancelled, "$.cancellation.refund").toString());

        await(() -> "PROCESSED".equals(refundStatus(ref)));
        assertThat(jdbc.queryForObject("SELECT reason FROM refund WHERE booking_id = ?", String.class, bookingId(ref)))
                .isEqualTo("CANCELLATION");
        assertThat(jdbc.queryForObject("SELECT amount FROM gateway_refund WHERE session_id = ?::uuid", java.math.BigDecimal.class,
                session)).isEqualByComparingTo(refund);
        List<String> kinds = json(t.send(get("/api/v1/notifications").with(asha)), "$.content[*].kind");
        assertThat(kinds).contains("BOOKING_CONFIRMED", "BOOKING_CANCELLED", "REFUND_PROCESSED");
        assertThat((List<?>) json(t.send(get("/api/v1/bookings/" + ref + "/refunds").with(asha)), "$")).hasSize(1);
    }

    // ---- helpers -------------------------------------------------------------------------------

    private String heldBooking(RequestPostProcessor who, int seat) throws Exception {
        MockHttpServletResponse r = t.book(who, 0, 4, "MANUAL", false, passenger("Asha Rao", 34, "S1", seat));
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        return json(r, "$.ref");
    }

    private MockHttpServletResponse pay(RequestPostProcessor who, String ref, String key) throws Exception {
        return t.send(post("/api/v1/bookings/" + ref + "/payments").with(who).header("Idempotency-Key", key));
    }

    private void outcome(String session, String body) throws Exception {
        MockHttpServletResponse r = t.send(post("/api/v1/sim-gateway/sessions/" + session + "/outcome")
                .contentType(MediaType.APPLICATION_JSON).content(body));
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
    }

    private MockHttpServletResponse callback(String body, String secret, long timestamp) throws Exception {
        return t.send(post("/api/v1/payments/callback").contentType(MediaType.APPLICATION_JSON)
                .header(CallbackSignature.TIMESTAMP_HEADER, timestamp)
                .header(CallbackSignature.SIGNATURE_HEADER, CallbackSignature.sign(secret, timestamp, body))
                .content(body));
    }

    private static String event(String eventId, String session, String status) {
        return """
                {"eventId":"%s","sessionId":"%s","merchantRef":"x","status":"%s","amount":"1.00","occurredAt":"%s"}"""
                .formatted(eventId, session, status, Instant.now());
    }

    private static long now() {
        return Instant.now().getEpochSecond();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private long bookingId(String ref) {
        return jdbc.queryForObject("SELECT id FROM booking WHERE public_ref = ?::uuid", Long.class, ref);
    }

    private String bookingStatus(String ref) {
        return jdbc.queryForObject("SELECT status FROM booking WHERE public_ref = ?::uuid", String.class, ref);
    }

    private String paymentStatus(String ref) {
        return jdbc.queryForObject("SELECT status FROM payment WHERE booking_id = ? ORDER BY id DESC LIMIT 1", String.class,
                bookingId(ref));
    }

    private String refundStatus(String ref) {
        return jdbc.query("SELECT status FROM refund WHERE booking_id = ?", (rs, n) -> rs.getString(1), bookingId(ref))
                .stream().findFirst().orElse(null);
    }

    private int allocations(String ref, String status) {
        return jdbc.queryForObject("SELECT count(*) FROM seat_allocation WHERE booking_id = ? AND status = ?", Integer.class,
                bookingId(ref), status);
    }

    private double holdSecondsLeft(String ref) {
        return jdbc.queryForObject("""
                SELECT extract(epoch FROM hold_expires_at - clock_timestamp()) FROM booking WHERE public_ref = ?::uuid""",
                Double.class, ref);
    }

    /** Callbacks arrive asynchronously over HTTP: wait (up to 10 s) for their effect. */
    private static void await(Supplier<Boolean> condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        while (!condition.get()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("Condition not reached within 10 seconds");
            }
            Thread.sleep(50);
        }
    }
}
