package com.berthline.reservation;

import static com.berthline.reservation.BookingTestSupport.json;
import static com.berthline.reservation.BookingTestSupport.passenger;
import static org.assertj.core.api.Assertions.assertThat;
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

/**
 * When confirmed seats run out: RAC places (2 on the fixture's RAC berth S1-3), then the waiting
 * list, here limited to 4 places so the limit can be tested.
 */
@SpringBootTest(properties = "berthline.booking.waitlist-limit=4")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RacWaitlistTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HoldExpiryService sweeper;

    private BookingTestSupport t;
    private InventoryFixture fx;
    private RequestPostProcessor asha;

    @BeforeEach
    void fillConfirmedSeats() {
        fx = new InventoryFixture(jdbc, LocalDate.of(2027, 5, 3));
        t = new BookingTestSupport(mvc, jdbc, fx);
        asha = t.newUser();
        for (String seat : List.of("S1-1", "S1-2", "S1-4", "S2-3", "S2-4")) {
            t.occupy(seat, 0, 4);
        }
    }

    @Test
    void racPlacesThenWaitingListNumbersInOrder() throws Exception {
        MockHttpServletResponse rac = t.book(asha, 0, 4, "AUTO", false, passenger("A One", 30, null, null), passenger("B Two", 30, null, null));
        assertThat(rac.getStatus()).isEqualTo(201);
        assertThat((List<String>) json(rac, "$.passengers[*].status")).containsExactly("RAC", "RAC");
        assertThat((List<Integer>) json(rac, "$.passengers[*].racNo")).containsExactly(1, 2);
        assertThat((List<String>) json(rac, "$.passengers[*].coachCode")).containsExactly("S1", "S1");
        assertThat((List<Integer>) json(rac, "$.passengers[*].seatNo")).containsExactly(3, 3); // sharing one side lower

        MockHttpServletResponse waiting = t.book(asha, 0, 4, "AUTO", false, passenger("C Three", 30, null, null), passenger("D Four", 30, null, null));
        assertThat((List<String>) json(waiting, "$.passengers[*].status")).containsExactly("WL", "WL");
        assertThat((List<Integer>) json(waiting, "$.passengers[*].wlNo")).containsExactly(1, 2);
        assertThat((List<Integer>) json(waiting, "$.passengers[*].waitlistPosition")).containsExactly(1, 2);
        assertThat((List<Object>) json(waiting, "$.passengers[*].seatNo")).containsOnlyNulls();

        MockHttpServletResponse availability = t.send(get("/api/v1/availability").param("train", fx.trainNumber)
                .param("from", fx.stations.get(0)).param("to", fx.stations.get(4)).param("date", fx.originDate.toString()));
        assertThat((String) json(availability, "$.classes[0].status")).isEqualTo("WAITLIST");
        assertThat((Integer) json(availability, "$.classes[0].waitlisted")).isEqualTo(2);
        assertThat(t.overlapViolations()).isZero();
    }

    @Test
    void aGroupCanBeSplitAcrossConfirmedRacAndWaitingList() throws Exception {
        jdbc.update("UPDATE seat_allocation SET status = 'CANCELLED' WHERE run_id = ? AND composition_seat_id = ?", fx.runId, fx.seat("S1-4"));

        MockHttpServletResponse group = t.book(asha, 0, 4, "AUTO", false, passenger("A", 30, null, null),
                passenger("B", 30, null, null), passenger("C", 30, null, null), passenger("D", 30, null, null));

        assertThat((List<String>) json(group, "$.passengers[*].status")).containsExactly("CNF", "RAC", "RAC", "WL");
        assertThat((List<String>) json(group, "$.passengers[*].bookedStatus")).containsExactly("CNF", "RAC", "RAC", "WL");
    }

    @Test
    void confirmedOnlyRefusesRacAndWaitingList() throws Exception {
        MockHttpServletResponse response = t.book(asha, 0, 4, "AUTO", true, passenger("A One", 30, null, null));

        assertThat(response.getStatus()).isEqualTo(409);
        assertThat((String) json(response, "$.code")).isEqualTo("NOT_ENOUGH_SEATS");
    }

    @Test
    void theWaitingListHasALimit() throws Exception {
        t.book(asha, 0, 4, "AUTO", false, passenger("Rac Ana", 30, null, null), passenger("Rac Bela", 30, null, null)); // RAC
        t.book(asha, 0, 4, "AUTO", false, passenger("Wait Ana", 30, null, null), passenger("Wait Bela", 30, null, null),
                passenger("Wait Cara", 30, null, null));                                                           // WL 1-3

        assertThat(t.book(asha, 0, 4, "AUTO", false, passenger("Wait Dina", 30, null, null), passenger("Wait Esha", 30, null, null))
                .getStatus()).as("would be 5 waiting, limit 4").isEqualTo(409);
        assertThat(t.book(asha, 0, 4, "AUTO", false, passenger("Wait Dina", 30, null, null)).getStatus()).isEqualTo(201);
    }

    @Test
    void positionsMoveUpWhenEarlierWaitingBookingsExpire() throws Exception {
        t.book(asha, 0, 4, "AUTO", false, passenger("Rac Ana", 30, null, null), passenger("Rac Bela", 30, null, null)); // RAC
        String first = json(t.book(asha, 0, 4, "AUTO", false, passenger("Wait Ana", 30, null, null)), "$.ref");
        String second = json(t.book(asha, 0, 4, "AUTO", false, passenger("Wait Bela", 30, null, null)), "$.ref");
        t.lapse(first);
        sweeper.sweep();

        MockHttpServletResponse view = t.send(get("/api/v1/bookings/" + second).with(asha));
        assertThat((Integer) json(view, "$.passengers[0].wlNo")).as("the number given never changes").isEqualTo(2);
        assertThat((Integer) json(view, "$.passengers[0].waitlistPosition")).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT status FROM waitlist_entry WHERE booking_id = (SELECT id FROM booking WHERE public_ref = ?::uuid)""",
                String.class, first)).isEqualTo("EXPIRED");
    }

    @Test
    void aBookingWithWaitingPassengersCanBeConfirmed() throws Exception {
        String ref = json(t.book(asha, 0, 4, "AUTO", false, passenger("Rac Ana", 30, null, null), passenger("Rac Bela", 30, null, null),
                passenger("Wait Ana", 30, null, null)), "$.ref");

        MockHttpServletResponse confirmed = t.confirm(asha, ref);

        assertThat((String) json(confirmed, "$.status")).isEqualTo("CONFIRMED");
        assertThat((List<String>) json(confirmed, "$.passengers[*].status")).containsExactly("RAC", "RAC", "WL");
    }

    @Test
    void simultaneousBookingsGetDistinctGaplessNumbers() throws Exception {
        List<Integer> statuses = BookingTestSupport.inParallel(6, i -> t.book(t.newUser(), 0, 4, "AUTO", false,
                passenger("Racer " + (char) ('A' + i), 30, null, null)).getStatus());

        assertThat(statuses).containsOnly(201);
        assertThat(jdbc.queryForList("""
                SELECT rac_no FROM booking_passenger bp JOIN booking b ON b.id = bp.booking_id
                WHERE b.run_id = ? AND bp.rac_no IS NOT NULL ORDER BY rac_no""", Integer.class, fx.runId)).containsExactly(1, 2);
        assertThat(jdbc.queryForList("SELECT wl_no FROM waitlist_entry WHERE run_id = ? ORDER BY wl_no", Integer.class, fx.runId))
                .containsExactly(1, 2, 3, 4);
        assertThat(t.overlapViolations()).isZero();
    }
}
