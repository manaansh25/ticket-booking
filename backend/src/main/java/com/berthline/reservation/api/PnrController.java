package com.berthline.reservation.api;

import com.berthline.reservation.application.BookingFacade;
import com.berthline.reservation.application.PnrView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "PNR status", description = "Public PNR enquiry (names masked)")
@RestController
@RequestMapping("/api/v1/pnr")
public class PnrController {

    private final BookingFacade bookings;

    PnrController(BookingFacade bookings) {
        this.bookings = bookings;
    }

    @Operation(summary = "Status of a PNR: journey and each passenger's booking and current status, names masked")
    @GetMapping("/{pnr}")
    public PnrView status(@PathVariable String pnr, HttpServletRequest request) {
        return bookings.pnr(pnr.strip(), request.getRemoteAddr());
    }
}
