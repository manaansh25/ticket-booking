package com.berthline.reservation.application;

import com.berthline.reservation.domain.Booking;
import com.berthline.reservation.domain.BookingPassenger;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.openpdf.text.Document;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.FontFactory;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.Rectangle;
import org.openpdf.text.pdf.ColumnText;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfPageEventHelper;
import org.openpdf.text.pdf.PdfWriter;
import org.springframework.stereotype.Component;

/**
 * The ticket as a PDF. Every page carries the simulation notice at the top and bottom: this is never a
 * valid travel document. Built-in PDF fonts only (Latin script); the rupee sign is written as "Rs.".
 */
@Component
class TicketDocument {

    static final String NOTICE = "SIMULATION - Berthline is a practice system. This is NOT a valid travel document.";

    private static final Color INK = new Color(0x1c, 0x1f, 0x23);
    private static final Color MUTED = new Color(0x5b, 0x63, 0x6b);
    private static final Color BRAND = new Color(0x0e, 0x5a, 0x4c);
    private static final Color RULE = new Color(0xd9, 0xdc, 0xd6);
    private static final Color WARN = new Color(0x9a, 0x3b, 0x12);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH);

    private final Font title = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 18, Font.NORMAL, BRAND);
    private final Font heading = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10, Font.NORMAL, INK);
    private final Font body = FontFactory.getFont(FontFactory.HELVETICA, 10, Font.NORMAL, INK);
    private final Font small = FontFactory.getFont(FontFactory.HELVETICA, 8, Font.NORMAL, MUTED);
    private final Font label = FontFactory.getFont(FontFactory.HELVETICA, 8, Font.NORMAL, MUTED);
    private final Font notice = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8, Font.NORMAL, WARN);

    byte[] render(Booking b, Instant generatedAt) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 40, 40, 56, 56);
        PdfWriter writer = PdfWriter.getInstance(doc, out);
        writer.setPageEvent(new PdfPageEventHelper() {
            @Override
            public void onEndPage(PdfWriter w, Document d) {
                Phrase text = new Phrase(NOTICE, notice);
                float centre = (d.left() + d.right()) / 2;
                ColumnText.showTextAligned(w.getDirectContent(), Element.ALIGN_CENTER, text, centre, d.top() + 24, 0);
                ColumnText.showTextAligned(w.getDirectContent(), Element.ALIGN_CENTER, text, centre, d.bottom() - 28, 0);
            }
        });
        doc.addTitle("Berthline ticket " + b.getPnr());
        doc.addCreator("Berthline (simulation)");
        doc.open();

        doc.add(new Paragraph("Berthline e-ticket (simulated)", title));
        doc.add(spaced(new Paragraph("PNR " + b.getPnr() + "   |   Booking " + b.getPublicRef(), heading), 4, 12));

        PdfPTable journey = table(new float[] {1, 1, 1});
        journey.addCell(field("Train", b.getTrainNumber() + " " + b.getTrainName()));
        journey.addCell(field("Class / quota", b.getTravelClass() + " / " + b.getQuota()));
        journey.addCell(field("Booking status", b.getStatus().name().replace('_', ' ')));
        journey.addCell(field("From", b.getBoardingName() + " (" + b.getBoardingCode() + ")"));
        journey.addCell(field("To", b.getDestinationName() + " (" + b.getDestinationCode() + ")"));
        journey.addCell(field("Journey date", b.getJourneyDate().format(DAY)));
        journey.addCell(field("Departs", b.getDepartureAt().format(WHEN)));
        journey.addCell(field("Arrives", b.getArrivalAt().format(WHEN)));
        journey.addCell(field("Total fare", "Rs. " + b.getFareTotal().toPlainString() + " (simulated fare)"));
        doc.add(journey);

        doc.add(spaced(new Paragraph("Passengers", heading), 16, 6));
        PdfPTable people = table(new float[] {0.4f, 2.4f, 0.6f, 0.6f, 1.6f, 1.6f});
        for (String h : new String[] {"#", "Name", "Age", "Sex", "Booking status", "Current status"}) {
            PdfPCell cell = new PdfPCell(new Phrase(h, label));
            cell.setBorder(Rectangle.BOTTOM);
            cell.setBorderColor(RULE);
            cell.setPadding(4);
            people.addCell(cell);
        }
        for (BookingPassenger p : b.getPassengers()) {
            people.addCell(plain(String.valueOf(p.getOrdinal())));
            people.addCell(plain(p.getName()));
            people.addCell(plain(String.valueOf(p.getAge())));
            people.addCell(plain(p.getGender()));
            people.addCell(plain(PnrFormat.booked(p)));
            people.addCell(plain(PnrFormat.current(p, null)));
        }
        doc.add(people);

        doc.add(spaced(new Paragraph("Times are local station times (India). RAC passengers share a side lower berth. "
                + "Waiting-list passengers may move up when others cancel; check the PNR status before travelling. "
                + "Fares, charges and rules are simulation settings, not official railway rules.", small), 16, 4));
        doc.add(new Paragraph("Generated " + generatedAt + " (UTC).", small));
        doc.close();
        return out.toByteArray();
    }

    private static Paragraph spaced(Paragraph p, float before, float after) {
        p.setSpacingBefore(before);
        p.setSpacingAfter(after);
        return p;
    }

    private static PdfPTable table(float[] widths) {
        PdfPTable t = new PdfPTable(widths);
        t.setWidthPercentage(100);
        return t;
    }

    private PdfPCell field(String name, String value) {
        Phrase phrase = new Phrase();
        phrase.add(new Phrase(name + "\n", label));
        phrase.add(new Phrase(value, body));
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setPadding(6);
        return cell;
    }

    private PdfPCell plain(String text) {
        PdfPCell cell = new PdfPCell(new Phrase(text, body));
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(RULE);
        cell.setPadding(4);
        return cell;
    }
}
