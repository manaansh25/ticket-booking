package com.berthline.reservation;

import static com.berthline.reservation.BookingTestSupport.json;
import static com.berthline.reservation.BookingTestSupport.passenger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.berthline.TestcontainersConfiguration;
import com.berthline.inventory.InventoryFixture;
import com.berthline.reservation.application.HoldExpiryService;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Holds expiring, being swept, confirmed, and confirmation racing expiry. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class HoldLifecycleTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HoldExpiryService sweeper;

    private InventoryFixture fx;
    private BookingTestSupport t;
    private RequestPostProcessor asha;

    @BeforeEach
    void setUp() {
        fx = new InventoryFixture(jdbc, LocalDate.of(2027, 4, 5));
        t = new BookingTestSupport(mvc, jdbc, fx);
        asha = t.newUser();
    }

    @Test
    void theSweeperExpiresLapsedHoldsAndLeavesLiveOnes() throws Exception {
        String lapsed = json(t.book(asha, 0, 4, "MANUAL", false, passenger("Asha Rao", 34, "S1", 1)), "$.ref");
        String live = json(t.book(asha, 0, 4, "MANUAL", false, passenger("Ravi Rao", 36, "S1", 2)), "$.ref");
        t.lapse(lapsed);

        assertThat(sweeper.sweep()).isGreaterThanOrEqualTo(1);

        assertThat(status(lapsed)).isEqualTo("EXPIRED");
        assertThat(status(live)).isEqualTo("LOCKED");
        assertThat(allocationStatuses(lapsed)).containsOnly("EXPIRED");
        assertThat((List<String>) json(detail(lapsed), "$.history[*].reason")).containsExactly("SEATS_HELD", "HOLD_EXPIRED");
        assertThat(sweeper.sweep()).as("nothing left to do").isZero();
    }

    @Test
    void confirmingTurnsHoldsIntoBookedSeats() throws Exception {
        String ref = json(t.book(asha, 0, 4, "MANUAL", false, passenger("Asha Rao", 34, "S1", 1), passenger("Ravi Rao", 36, "S1", 2)), "$.ref");

        MockHttpServletResponse confirmed = t.confirm(asha, ref);

        assertThat(confirmed.getStatus()).isEqualTo(200);
        assertThat((String) json(confirmed, "$.status")).isEqualTo("CONFIRMED");
        assertThat((Object) json(confirmed, "$.holdExpiresAt")).isNull();
        assertThat((List<String>) json(confirmed, "$.history[*].to")).containsExactly("LOCKED", "PAYMENT_PENDING", "CONFIRMED");
        assertThat(allocationStatuses(ref)).containsOnly("CONFIRMED");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM seat_allocation WHERE expires_at IS NOT NULL
                  AND booking_id = (SELECT id FROM booking WHERE public_ref = ?::uuid)""", Integer.class, ref)).isZero();

        // A confirmed booking can be neither confirmed again, nor released, nor swept.
        assertThat((String) json(t.confirm(asha, ref), "$.code")).isEqualTo("BOOKING_NOT_CONFIRMABLE");
        assertThat(t.send(delete("/api/v1/bookings/" + ref + "/hold").with(asha)).getStatus()).isEqualTo(409);
        sweeper.sweep();
        assertThat(status(ref)).isEqualTo("CONFIRMED");
    }

    @Test
    void anExpiredHoldCannotBeConfirmedEvenBeforeTheSweep() throws Exception {
        String ref = json(t.book(asha, 0, 4, "MANUAL", false, passenger("Asha Rao", 34, "S1", 1)), "$.ref");
        t.lapse(ref);

        MockHttpServletResponse refused = t.confirm(asha, ref);

        assertThat(refused.getStatus()).isEqualTo(409);
        assertThat((String) json(refused, "$.code")).isEqualTo("HOLD_EXPIRED");
        assertThat(status(ref)).isEqualTo("EXPIRED");
        assertThat(allocationStatuses(ref)).containsOnly("EXPIRED");
    }

    @Test
    void oneExpiredSeatMeansNoSeatIsConfirmed() throws Exception {
        String ref = json(t.book(asha, 0, 4, "MANUAL", false, passenger("Asha Rao", 34, "S1", 1), passenger("Ravi Rao", 36, "S1", 2)), "$.ref");
        jdbc.update("""
                UPDATE seat_allocation SET expires_at = clock_timestamp() - interval '1 second'
                WHERE composition_seat_id = ? AND booking_id = (SELECT id FROM booking WHERE public_ref = ?::uuid)""",
                fx.seat("S1-2"), ref);

        assertThat((String) json(t.confirm(asha, ref), "$.code")).isEqualTo("HOLD_EXPIRED");
        assertThat(allocationStatuses(ref)).doesNotContain("CONFIRMED");
    }

    @Test
    void confirmationRacingTheSweeperEndsOneWayOrTheOtherNeverHalfway() throws Exception {
        for (int round = 0; round < 12; round++) {
            String ref = json(t.book(t.newUser(), 0, 4, "AUTO", false, passenger("Racer", 30, null, null)), "$.ref");
            String owner = jdbc.queryForObject("SELECT user_id::text FROM booking WHERE public_ref = ?::uuid", String.class, ref);
            // Expire the hold a few milliseconds from now, then confirm and sweep at the same moment.
            jdbc.update("""
                    UPDATE seat_allocation SET expires_at = clock_timestamp() + interval '40 milliseconds'
                    WHERE booking_id = (SELECT id FROM booking WHERE public_ref = ?::uuid)""", ref);
            jdbc.update("UPDATE booking SET hold_expires_at = clock_timestamp() + interval '40 milliseconds' WHERE public_ref = ?::uuid", ref);
            Thread.sleep(35);
            RequestPostProcessor user = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                    .jwt().jwt(j -> j.subject(owner));
            BookingTestSupport.inParallel(2, i -> i == 0 ? t.confirm(user, ref).getStatus() : sweeper.sweep());

            String status = status(ref);
            List<String> allocations = allocationStatuses(ref);
            if ("CONFIRMED".equals(status)) {
                assertThat(allocations).as("round " + round).containsOnly("CONFIRMED");
            } else {
                assertThat(status).as("round " + round).isEqualTo("EXPIRED");
                assertThat(allocations).as("round " + round).doesNotContain("CONFIRMED", "HELD");
            }
            jdbc.update("UPDATE seat_allocation SET status = 'CANCELLED' WHERE run_id = ? AND status = 'CONFIRMED'", fx.runId);
        }
        assertThat(t.overlapViolations()).isZero();
    }

    @Test
    void onlyTheOwnerCanConfirm() throws Exception {
        String ref = json(t.book(asha, 0, 4, "MANUAL", false, passenger("Asha Rao", 34, "S1", 1)), "$.ref");

        assertThat(t.confirm(t.newUser(), ref).getStatus()).isEqualTo(404);
        assertThat(status(ref)).isEqualTo("LOCKED");
    }

    private String status(String ref) {
        return jdbc.queryForObject("SELECT status FROM booking WHERE public_ref = ?::uuid", String.class, ref);
    }

    private List<String> allocationStatuses(String ref) {
        return jdbc.queryForList("""
                SELECT status FROM seat_allocation WHERE booking_id = (SELECT id FROM booking WHERE public_ref = ?::uuid)""",
                String.class, ref);
    }

    private MockHttpServletResponse detail(String ref) throws Exception {
        String owner = jdbc.queryForObject("SELECT user_id::text FROM booking WHERE public_ref = ?::uuid", String.class, ref);
        return t.send(get("/api/v1/bookings/" + ref)
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt().jwt(j -> j.subject(owner))));
    }

}
