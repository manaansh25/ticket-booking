package com.berthline.reservation;

import static com.berthline.reservation.BookingTestSupport.json;
import static com.berthline.reservation.BookingTestSupport.passenger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.berthline.TestcontainersConfiguration;
import com.berthline.inventory.InventoryFixture;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openpdf.text.pdf.PdfReader;
import org.openpdf.text.pdf.parser.PdfTextExtractor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest(properties = "berthline.pnr.enquiries-per-minute=1000")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PnrTicketNotificationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private BookingTestSupport t;
    private RequestPostProcessor asha;

    @BeforeEach
    void setUp() {
        t = new BookingTestSupport(mvc, jdbc, new InventoryFixture(jdbc, LocalDate.of(2027, 6, 14)));
        asha = t.newUser();
    }

    // ---- PNR -----------------------------------------------------------------------------------

    @Test
    void aPnrIsGivenOnConfirmationOnly() throws Exception {
        MockHttpServletResponse held = t.book(asha, 0, 4, "MANUAL", false, passenger("Asha Rao", 34, "S1", 1));
        assertThat((Object) json(held, "$.pnr")).isNull();

        MockHttpServletResponse confirmed = t.confirm(asha, json(held, "$.ref"));

        assertThat((String) json(confirmed, "$.pnr")).matches("^[1-9][0-9]{9}$");
        assertThat((String) json(confirmed, "$.confirmedAt")).isNotNull();
    }

    @Test
    void pnrStatusIsPublicWithMaskedNames() throws Exception {
        String ref = confirmedRef(passenger("Asha Rao", 34, "S1", 1), passenger("Ravi Kumar Rao", 36, "S1", 2));
        String pnr = pnrOf(ref);

        MockHttpServletResponse status = t.send(get("/api/v1/pnr/" + pnr));

        assertThat(status.getStatus()).isEqualTo(200);
        assertThat((List<String>) json(status, "$.passengers[*].name")).containsExactly("A*** R***", "R*** K*** R***");
        assertThat((List<String>) json(status, "$.passengers[*].bookingStatus")).containsExactly("CNF/S1/1/LB", "CNF/S1/2/UB");
        assertThat((String) json(status, "$.bookingStatus")).isEqualTo("CONFIRMED");
        assertThat(status.getContentAsString()).doesNotContain("Asha").doesNotContain("userId").doesNotContain("payment");
    }

    @Test
    void unknownOrMalformedPnrsAreNotFound() throws Exception {
        assertThat(t.send(get("/api/v1/pnr/0123456789")).getStatus()).isEqualTo(404);
        assertThat(t.send(get("/api/v1/pnr/abc")).getStatus()).isEqualTo(404);
        assertThat(t.send(get("/api/v1/pnr/9999999999")).getStatus()).isEqualTo(404);
    }

    @Test
    void pnrStatusShowsCancellationsAndWaitingPositions() throws Exception {
        for (String seat : List.of("S1-1", "S1-2", "S1-4", "S2-3", "S2-4")) {
            t.occupy(seat, 0, 4);
        }
        String ref = confirmedRef(passenger("Rac One", 30, null, null), passenger("Rac Two", 30, null, null),
                passenger("Wait One", 30, null, null));
        t.send(post("/api/v1/bookings/" + ref + "/cancellations").with(asha).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content("{\"passengers\":[1]}"));

        MockHttpServletResponse status = t.send(get("/api/v1/pnr/" + pnrOf(ref)));

        assertThat((List<String>) json(status, "$.passengers[*].bookingStatus")).containsExactly("RAC/1", "RAC/2", "WL/1");
        // Passenger 1 cancelled: their RAC place went to the waiting passenger.
        assertThat((List<String>) json(status, "$.passengers[*].currentStatus")).containsExactly("CAN", "RAC/S1/3", "RAC/S1/3");
        assertThat((String) json(status, "$.bookingStatus")).isEqualTo("PARTIALLY_CANCELLED");
    }

    // ---- ticket --------------------------------------------------------------------------------

    @Test
    void theTicketIsAPdfMarkedAsASimulation() throws Exception {
        String ref = confirmedRef(passenger("Asha Rao", 34, "S1", 1));
        String pnr = pnrOf(ref);

        MockHttpServletResponse pdf = t.send(get("/api/v1/bookings/" + ref + "/ticket.pdf").with(asha));

        assertThat(pdf.getStatus()).isEqualTo(200);
        assertThat(pdf.getContentType()).isEqualTo("application/pdf");
        assertThat(pdf.getHeader("Content-Disposition")).contains("berthline-ticket-" + pnr + ".pdf");
        byte[] bytes = pdf.getContentAsByteArray();
        assertThat(new String(bytes, 0, 5)).isEqualTo("%PDF-");
        try (PdfReader reader = new PdfReader(bytes)) {
            PdfTextExtractor text = new PdfTextExtractor(reader);
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                assertThat(text.getTextFromPage(page)).contains("NOT a valid travel document");
            }
            assertThat(text.getTextFromPage(1)).contains(pnr).contains("Asha Rao").contains("CNF/S1/1/LB");
        }
    }

    @Test
    void thereIsNoTicketBeforeConfirmationAndNoneForOthers() throws Exception {
        String held = json(t.book(asha, 0, 4, "MANUAL", false, passenger("Asha Rao", 34, "S1", 1)), "$.ref");
        MockHttpServletResponse early = t.send(get("/api/v1/bookings/" + held + "/ticket.pdf").with(asha));
        assertThat(early.getStatus()).isEqualTo(409);

        t.confirm(asha, held);
        assertThat(t.send(get("/api/v1/bookings/" + held + "/ticket.pdf").with(t.newUser())).getStatus()).isEqualTo(404);
        assertThat(t.send(get("/api/v1/bookings/" + held + "/ticket.pdf")).getStatus()).isEqualTo(401);
    }

    // ---- notifications -------------------------------------------------------------------------

    @Test
    void confirmationAndCancellationNotifyTheOwnerAndLogASimulatedEmail() throws Exception {
        String ref = confirmedRef(passenger("Asha Rao", 34, "S1", 1));
        t.send(post("/api/v1/bookings/" + ref + "/cancellations").with(asha).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content("{}"));

        MockHttpServletResponse list = t.send(get("/api/v1/notifications").with(asha));
        assertThat((List<String>) json(list, "$.content[*].kind")).containsExactly("BOOKING_CANCELLED", "BOOKING_CONFIRMED");
        assertThat((String) json(list, "$.content[1].title")).contains(pnrOf(ref));
        assertThat((Integer) json(t.send(get("/api/v1/notifications/unread-count").with(asha)), "$.unread")).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM email_log e JOIN notification n ON n.id = e.notification_id
                WHERE n.booking_ref = ?::uuid""", Integer.class, ref)).isEqualTo(2);

        Number id = json(list, "$.content[0].id");
        RequestPostProcessor ravi = t.newUser();
        assertThat(t.send(post("/api/v1/notifications/" + id + "/read").with(ravi)).getStatus()).isEqualTo(404);
        assertThat(t.send(post("/api/v1/notifications/" + id + "/read").with(asha)).getStatus()).isEqualTo(204);
        assertThat((Integer) json(t.send(get("/api/v1/notifications/unread-count").with(asha)), "$.unread")).isEqualTo(1);
        t.send(post("/api/v1/notifications/read-all").with(asha));
        assertThat((Integer) json(t.send(get("/api/v1/notifications/unread-count").with(asha)), "$.unread")).isZero();
        assertThat((List<?>) json(t.send(get("/api/v1/notifications").with(ravi)), "$.content")).isEmpty();
    }

    private String confirmedRef(String... passengers) throws Exception {
        boolean manual = passengers[0].contains("\"seat\"");
        MockHttpServletResponse r = t.book(asha, 0, 4, manual ? "MANUAL" : "AUTO", false, passengers);
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        String ref = json(r, "$.ref");
        assertThat(t.confirm(asha, ref).getStatus()).isEqualTo(200);
        return ref;
    }

    private String pnrOf(String ref) {
        return jdbc.queryForObject("SELECT pnr FROM booking WHERE public_ref = ?::uuid", String.class, ref);
    }
}
