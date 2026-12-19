package com.berthline.reservation;

import static com.berthline.reservation.BookingTestSupport.json;
import static com.berthline.reservation.BookingTestSupport.passenger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.berthline.TestcontainersConfiguration;
import com.berthline.inventory.InventoryFixture;
import com.berthline.reservation.application.HoldExpiryService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Cancellation (full and per passenger) and the promotion of RAC and waiting passengers into the freed
 * places, on the small fixture: confirmable seats S1-1, S1-2, S1-4, S2-3, S2-4 and one RAC berth S1-3
 * (two places). Fixture journeys are months ahead, so the 48-hour flat charge applies (SL: Rs. 120).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class CancellationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HoldExpiryService sweeper;

    private BookingTestSupport t;
    private InventoryFixture fx;

    @BeforeEach
    void setUp() {
        fx = new InventoryFixture(jdbc, LocalDate.of(2027, 6, 7));
        t = new BookingTestSupport(mvc, jdbc, fx);
    }

    // ---- cancelling ----------------------------------------------------------------------------

    @Test
    void cancellingAWholeBookingFreesItsSeatsAndRecordsTheCharges() throws Exception {
        RequestPostProcessor asha = t.newUser();
        String ref = confirmed(asha, 0, 4, passenger("Asha Rao", 34, "S1", 1), passenger("Ravi Rao", 36, "S1", 2));

        MockHttpServletResponse r = cancel(asha, ref, null, key());

        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        assertThat((String) json(r, "$.booking.status")).isEqualTo("CANCELLED");
        assertThat((List<String>) json(r, "$.booking.passengers[*].status")).containsExactly("CAN", "CAN");
        assertThat((String) json(r, "$.booking.cancelledAt")).isNotNull();
        assertThat((List<String>) json(r, "$.cancellation.passengers[*].rule")).containsOnly("FLAT_48H_OR_MORE");
        assertThat(new BigDecimal(json(r, "$.cancellation.charge").toString())).isEqualByComparingTo("240");
        BigDecimal fare = new BigDecimal(json(r, "$.cancellation.fare").toString());
        assertThat(new BigDecimal(json(r, "$.cancellation.refund").toString())).isEqualByComparingTo(fare.subtract(new BigDecimal("240")));
        assertThat(activeAllocations(ref)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM seat_allocation WHERE booking_id = ? AND status = 'CANCELLED'",
                Integer.class, bookingId(ref))).isEqualTo(2);
        // The seat is bookable again.
        RequestPostProcessor ravi = t.newUser();
        assertThat(t.book(ravi, 0, 4, "MANUAL", false, passenger("Mira Das", 30, "S1", 1)).getStatus()).isEqualTo(201);
        assertThat(t.overlapViolations()).isZero();
    }

    @Test
    void passengersCanBeCancelledOneByOne() throws Exception {
        RequestPostProcessor asha = t.newUser();
        String ref = confirmed(asha, 0, 4, passenger("Asha Rao", 34, "S1", 1), passenger("Ravi Rao", 36, "S1", 2),
                passenger("Mira Rao", 12, "S1", 4));

        MockHttpServletResponse first = cancel(asha, ref, "[2]", key());
        assertThat((String) json(first, "$.booking.status")).isEqualTo("PARTIALLY_CANCELLED");
        assertThat((List<String>) json(first, "$.booking.passengers[*].status")).containsExactly("CNF", "CAN", "CNF");
        assertThat(activeAllocations(ref)).isEqualTo(2);

        MockHttpServletResponse again = cancel(asha, ref, "[2]", key());
        assertThat(again.getStatus()).isEqualTo(409);
        assertThat((String) json(again, "$.code")).isEqualTo("PASSENGER_ALREADY_CANCELLED");

        MockHttpServletResponse rest = cancel(asha, ref, null, key());
        assertThat((String) json(rest, "$.booking.status")).isEqualTo("CANCELLED");
        assertThat((List<Integer>) json(rest, "$.cancellation.passengers[*].ordinal")).containsExactly(1, 3);
        assertThat((List<?>) json(rest, "$.booking.cancellations")).hasSize(2);

        MockHttpServletResponse nothingLeft = cancel(asha, ref, null, key());
        assertThat(nothingLeft.getStatus()).isEqualTo(409);
        assertThat((String) json(nothingLeft, "$.code")).isEqualTo("BOOKING_NOT_CANCELLABLE");
    }

    @Test
    void anotherPassengersSegmentOnTheSameBerthIsUntouched() throws Exception {
        RequestPostProcessor asha = t.newUser();
        RequestPostProcessor ravi = t.newUser();
        String early = confirmed(asha, 0, 2, passenger("Asha Rao", 34, "S1", 1));
        String late = confirmed(ravi, 2, 4, passenger("Ravi Kumar", 40, "S1", 1));

        cancel(asha, early, null, key());

        assertThat(activeAllocations(late)).isEqualTo(1);
        assertThat(status(late)).isEqualTo("CONFIRMED");
        // The freed half of the berth can be booked; the other half still cannot.
        assertThat(t.book(t.newUser(), 0, 2, "MANUAL", false, passenger("Mira Das", 30, "S1", 1)).getStatus()).isEqualTo(201);
        assertThat(t.book(t.newUser(), 1, 3, "MANUAL", false, passenger("Zoya Ali", 30, "S1", 1)).getStatus()).isEqualTo(409);
        assertThat(t.overlapViolations()).isZero();
    }

    @Test
    void retryingWithTheSameKeyReplaysTheCancellation() throws Exception {
        RequestPostProcessor asha = t.newUser();
        String ref = confirmed(asha, 0, 4, passenger("Asha Rao", 34, "S1", 1), passenger("Ravi Rao", 36, "S1", 2));
        String key = key();

        MockHttpServletResponse first = cancel(asha, ref, "[1]", key);
        MockHttpServletResponse replay = cancel(asha, ref, "[1]", key);

        assertThat(replay.getStatus()).isEqualTo(201);
        assertThat(replay.getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat((String) json(replay, "$.cancellation.ref")).isEqualTo(json(first, "$.cancellation.ref"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cancellation WHERE booking_id = ?", Integer.class, bookingId(ref)))
                .isEqualTo(1);
        assertThat(cancel(asha, ref, "[2]", key).getStatus()).as("same key, different request").isEqualTo(422);
    }

    @Test
    void onlyTheOwnerCanCancelAndOnlyAConfirmedBooking() throws Exception {
        RequestPostProcessor asha = t.newUser();
        String held = json(t.book(asha, 0, 4, "MANUAL", false, passenger("Asha Rao", 34, "S1", 1)), "$.ref");
        MockHttpServletResponse notConfirmed = cancel(asha, held, null, key());
        assertThat(notConfirmed.getStatus()).isEqualTo(409);
        assertThat((String) json(notConfirmed, "$.code")).isEqualTo("BOOKING_NOT_CANCELLABLE");

        t.confirm(asha, held);
        assertThat(cancel(t.newUser(), held, null, key()).getStatus()).isEqualTo(404);
        assertThat(cancel(asha, held, "[3]", key()).getStatus()).isEqualTo(400);
        assertThat(t.send(post("/api/v1/bookings/" + held + "/cancellations").with(asha)).getStatus())
                .as("no Idempotency-Key").isEqualTo(400);
    }

    @Test
    void chargesDependOnTimeLeftAndNothingAfterDeparture() throws Exception {
        RequestPostProcessor asha = t.newUser();
        String soon = confirmed(asha, 0, 4, passenger("Asha Rao", 34, "S1", 1));
        departIn(soon, "20 hours");
        MockHttpServletResponse r = cancel(asha, soon, null, key());
        assertThat((String) json(r, "$.cancellation.passengers[0].rule")).isEqualTo("PERCENT_12_TO_48H");

        String gone = confirmed(asha, 0, 4, passenger("Ravi Rao", 34, "S1", 2));
        departIn(gone, "-1 minute");
        MockHttpServletResponse late = cancel(asha, gone, null, key());
        assertThat(late.getStatus()).isEqualTo(409);
        assertThat((String) json(late, "$.code")).isEqualTo("TRAIN_DEPARTED");
    }

    // ---- promotion -----------------------------------------------------------------------------

    @Test
    void aCancellationMovesRacUpToConfirmedAndTheWaitingListUpToRac() throws Exception {
        occupyAllButS1_4();
        RequestPostProcessor asha = t.newUser();
        RequestPostProcessor bela = t.newUser();
        RequestPostProcessor cara = t.newUser();
        String a = confirmed(asha, 0, 4, passenger("Asha Rao", 34, null, null));                  // CNF S1-4
        String b = confirmed(bela, 0, 4, passenger("Bela One", 30, null, null), passenger("Bela Two", 30, null, null)); // RAC 1-2
        String c = confirmed(cara, 0, 4, passenger("Cara Wait", 30, null, null));                  // WL 1
        assertThat(passengerStatuses(b)).containsExactly("RAC", "RAC");
        assertThat(passengerStatuses(c)).containsExactly("WL");

        cancel(asha, a, null, key());

        MockHttpServletResponse bView = t.send(get("/api/v1/bookings/" + b).with(bela));
        assertThat((List<String>) json(bView, "$.passengers[*].status")).containsExactly("CNF", "RAC");
        assertThat((List<String>) json(bView, "$.passengers[*].bookedStatus")).containsExactly("RAC", "RAC");
        assertThat((String) json(bView, "$.passengers[0].coachCode") + "-" + json(bView, "$.passengers[0].seatNo")).isEqualTo("S1-4");
        MockHttpServletResponse cView = t.send(get("/api/v1/bookings/" + c).with(cara));
        assertThat((List<String>) json(cView, "$.passengers[*].status")).containsExactly("RAC");
        assertThat((Integer) json(cView, "$.passengers[0].seatNo")).isEqualTo(3);
        assertThat((Integer) json(cView, "$.passengers[0].wlNo")).as("the number given is kept").isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM seat_allocation WHERE booking_id = ? AND status = 'PROMOTED'",
                Integer.class, bookingId(b))).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM waitlist_entry WHERE booking_id = ?", String.class, bookingId(c)))
                .isEqualTo("PROMOTED");
        assertThat(notificationKinds(bela)).contains("PASSENGER_PROMOTED");
        assertThat(notificationKinds(cara)).contains("PASSENGER_PROMOTED");
        assertThat(t.overlapViolations()).isZero();
        assertThat(placesConsistent()).isTrue();
    }

    @Test
    void aWaitingPassengerMovesOnlyIfTheirWholeJourneyFits() throws Exception {
        occupyAllButS1_4();
        t.occupy("S1-4", 0, 2);
        RequestPostProcessor asha = t.newUser();
        String a = confirmed(asha, 2, 4, passenger("Asha Rao", 34, "S1", 4));                       // S1-4 for [2,4)
        confirmed(t.newUser(), 0, 4, passenger("Rac One", 30, null, null), passenger("Rac Two", 30, null, null));
        RequestPostProcessor cara = t.newUser();
        RequestPostProcessor dina = t.newUser();
        String longTrip = confirmed(cara, 0, 4, passenger("Cara Long", 30, null, null));            // WL 1, [0,4)
        String shortTrip = confirmed(dina, 2, 4, passenger("Dina Short", 30, null, null));          // WL 2, [2,4)

        cancel(asha, a, null, key());

        assertThat(passengerStatuses(longTrip)).as("S1-4 is not free from the start").containsExactly("WL");
        assertThat(passengerStatuses(shortTrip)).containsExactly("CNF");
        MockHttpServletResponse view = t.send(get("/api/v1/bookings/" + longTrip).with(cara));
        assertThat((Integer) json(view, "$.passengers[0].waitlistPosition")).isEqualTo(1);
        assertThat(t.overlapViolations()).isZero();
    }

    @Test
    void unpaidBookingsKeepTheirPlaceButAreNotPromoted() throws Exception {
        occupyAllButS1_4();
        RequestPostProcessor asha = t.newUser();
        String a = confirmed(asha, 0, 4, passenger("Asha Rao", 34, null, null));
        String unpaid = json(t.book(t.newUser(), 0, 4, "AUTO", false, passenger("Rac Held", 30, null, null)), "$.ref");
        assertThat(passengerStatuses(unpaid)).containsExactly("RAC");

        cancel(asha, a, null, key());

        assertThat(passengerStatuses(unpaid)).containsExactly("RAC");
        assertThat(t.book(t.newUser(), 0, 4, "MANUAL", false, passenger("Mira Das", 30, "S1", 4)).getStatus())
                .as("the freed seat is simply free").isEqualTo(201);
    }

    @Test
    void anExpiredHoldPromotesWaitingPassengersOfPaidBookings() throws Exception {
        occupyAllButS1_4();
        String held = json(t.book(t.newUser(), 0, 4, "MANUAL", false, passenger("Held Seat", 30, "S1", 4)), "$.ref");
        String rac = confirmed(t.newUser(), 0, 4, passenger("Rac One", 30, null, null), passenger("Rac Two", 30, null, null));
        String wl = confirmed(t.newUser(), 0, 4, passenger("Wait One", 30, null, null));
        assertThat(passengerStatuses(wl)).containsExactly("WL");

        t.lapse(held);
        sweeper.sweep();

        assertThat(passengerStatuses(rac)).containsExactly("CNF", "RAC");
        assertThat(passengerStatuses(wl)).containsExactly("RAC");
        assertThat(placesConsistent()).isTrue();
    }

    /**
     * Scenario 12: cancellations (with promotion) running at the same moment as new bookings on the same
     * coach. Nothing may be double-booked, and every passenger's status must match the place they hold.
     */
    @Test
    void promotionRacingNewBookingsNeverDoubleBooks() throws Exception {
        InventoryFixture big = InventoryFixture.largeSleeper(jdbc, LocalDate.of(2027, 6, 8));
        BookingTestSupport s = new BookingTestSupport(mvc, jdbc, big);
        List<RequestPostProcessor> owners = new java.util.ArrayList<>();
        List<String> refs = new java.util.ArrayList<>();
        for (int i = 0; i < 90; i++) {       // 63 confirmed, 18 RAC, 9 waiting
            RequestPostProcessor who = s.newUser();
            MockHttpServletResponse r = s.book(who, 0, 4, "AUTO", false, passenger("Pax " + (char) ('A' + i % 26), 30, null, null));
            assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
            String ref = json(r, "$.ref");
            assertThat(s.confirm(who, ref).getStatus()).isEqualTo(200);
            owners.add(who);
            refs.add(ref);
        }

        List<Integer> statuses = BookingTestSupport.inParallel(40, i -> {
            if (i % 2 == 0) {
                int victim = i * 3 / 2;  // spread over confirmed bookings
                return cancel(owners.get(victim), refs.get(victim), null, key()).getStatus();
            }
            RequestPostProcessor who = s.newUser();
            MockHttpServletResponse r = s.book(who, 0, 4, "AUTO", false, passenger("New " + (char) ('A' + i % 26), 30, null, null));
            if (r.getStatus() == 201) {
                s.confirm(who, json(r, "$.ref"));
            }
            return r.getStatus();
        });

        assertThat(statuses).allMatch(code -> code == 201 || code == 409 || code == 503);
        assertThat(statuses.stream().filter(code -> code == 201).count()).isGreaterThanOrEqualTo(30);
        assertThat(s.overlapViolations()).isZero();
        assertThat(placesConsistent()).isTrue();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM seat_allocation WHERE run_id = ? AND status = 'CONFIRMED' AND kind = 'CNF'""",
                Integer.class, big.runId)).isLessThanOrEqualTo(63);
    }

    // ---- helpers -------------------------------------------------------------------------------

    private void occupyAllButS1_4() {
        for (String seat : List.of("S1-1", "S1-2", "S2-3", "S2-4")) {
            t.occupy(seat, 0, 4);
        }
    }

    private String confirmed(RequestPostProcessor who, int from, int to, String... passengers) throws Exception {
        MockHttpServletResponse r = t.book(who, from, to, passengers[0].contains("seat") ? "MANUAL" : "AUTO", false, passengers);
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        String ref = json(r, "$.ref");
        MockHttpServletResponse c = t.confirm(who, ref);
        assertThat(c.getStatus()).as(c.getContentAsString()).isEqualTo(200);
        return ref;
    }

    private MockHttpServletResponse cancel(RequestPostProcessor who, String ref, String passengers, String key) throws Exception {
        return t.send(post("/api/v1/bookings/" + ref + "/cancellations").with(who).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(passengers == null ? "{}" : "{\"passengers\":" + passengers + "}"));
    }

    private void departIn(String ref, String interval) {
        jdbc.update("""
                UPDATE booking SET departure_at = (clock_timestamp() AT TIME ZONE 'Asia/Kolkata') + ?::interval
                WHERE public_ref = ?::uuid""", interval, ref);
    }

    private List<String> passengerStatuses(String ref) {
        return jdbc.queryForList("""
                SELECT bp.status FROM booking_passenger bp JOIN booking b ON b.id = bp.booking_id
                WHERE b.public_ref = ?::uuid ORDER BY bp.ordinal""", String.class, ref);
    }

    private List<String> notificationKinds(RequestPostProcessor who) throws Exception {
        return json(t.send(get("/api/v1/notifications").with(who)), "$.content[*].kind");
    }

    private String status(String ref) {
        return jdbc.queryForObject("SELECT status FROM booking WHERE public_ref = ?::uuid", String.class, ref);
    }

    private long bookingId(String ref) {
        return jdbc.queryForObject("SELECT id FROM booking WHERE public_ref = ?::uuid", Long.class, ref);
    }

    private int activeAllocations(String ref) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM seat_allocation WHERE booking_id = ? AND status IN ('HELD', 'CONFIRMED')""",
                Integer.class, bookingId(ref));
    }

    /**
     * Every passenger of a paid booking holds exactly what their status says: CNF one confirmed seat, RAC one
     * RAC place, WL one waiting entry, CAN nothing; and the berth recorded on the passenger is the one held.
     */
    private boolean placesConsistent() {
        Integer wrong = jdbc.queryForObject("""
                SELECT count(*) FROM booking_passenger bp JOIN booking b ON b.id = bp.booking_id
                LEFT JOIN LATERAL (SELECT count(*) AS n, min(sa.kind) AS kind, min(cc.coach_code) AS coach, min(ls.seat_no) AS seat
                                   FROM seat_allocation sa
                                   JOIN composition_seat cs ON cs.id = sa.composition_seat_id
                                   JOIN composition_coach cc ON cc.id = cs.composition_coach_id
                                   JOIN layout_seat ls ON ls.id = cs.layout_seat_id
                                   WHERE sa.booking_passenger_id = bp.id AND sa.status IN ('HELD', 'CONFIRMED')) a ON true
                LEFT JOIN LATERAL (SELECT count(*) AS n FROM waitlist_entry w
                                   WHERE w.booking_passenger_id = bp.id AND w.status = 'WAITING') w ON true
                WHERE b.status IN ('CONFIRMED', 'PARTIALLY_CANCELLED', 'CANCELLED') AND NOT (
                      (bp.status = 'CNF' AND a.n = 1 AND a.kind = 'CNF' AND w.n = 0 AND a.coach = bp.coach_code AND a.seat = bp.seat_no)
                   OR (bp.status = 'RAC' AND a.n = 1 AND a.kind = 'RAC' AND w.n = 0 AND a.coach = bp.coach_code AND a.seat = bp.seat_no)
                   OR (bp.status = 'WL' AND a.n = 0 AND w.n = 1)
                   OR (bp.status = 'CAN' AND a.n = 0 AND w.n = 0))""", Integer.class);
        return wrong == 0;
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
