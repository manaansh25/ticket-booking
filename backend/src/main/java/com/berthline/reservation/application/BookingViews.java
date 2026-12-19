package com.berthline.reservation.application;

import com.berthline.reservation.domain.Booking;
import com.berthline.reservation.infrastructure.CancellationStore;
import com.berthline.reservation.infrastructure.StatusHistoryStore;
import com.berthline.inventory.InventoryApi;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Turns bookings into what the API returns. */
@Component
class BookingViews {

    private final StatusHistoryStore history;
    private final CancellationStore cancellations;
    private final InventoryApi inventory;
    private final JsonMapper json;

    BookingViews(StatusHistoryStore history, CancellationStore cancellations, InventoryApi inventory, JsonMapper json) {
        this.history = history;
        this.cancellations = cancellations;
        this.inventory = inventory;
        this.json = json;
    }

    BookingView detail(Booking b, Instant now) {
        return new BookingView(b.getPublicRef(), b.getPnr(), b.getStatus(), b.getHoldExpiresAt(), holdActive(b, now),
                new BookingView.Train(b.getTrainNumber(), b.getTrainName()),
                new BookingView.Station(b.getBoardingCode(), b.getBoardingName()),
                new BookingView.Station(b.getDestinationCode(), b.getDestinationName()),
                b.getDepartureAt(), b.getArrivalAt(), b.getJourneyDate(), b.getTravelClass(), b.getQuota(),
                b.getAllocationMode(),
                passengers(b),
                b.getFareTotal(), json.readTree(b.getFareBreakdown()), b.getCreatedAt(), b.getConfirmedAt(),
                b.getCancelledAt(),
                history.of(b.getId()).stream()
                        .map(e -> new BookingView.StatusChange(e.fromStatus(), e.toStatus(), e.reason(), e.at())).toList(),
                cancellations.forBooking(b.getId()).stream().map(BookingViews::cancellation).toList());
    }

    static BookingView.Cancellation cancellation(CancellationStore.Cancellation c) {
        return new BookingView.Cancellation(c.publicRef(), c.createdAt(), c.hoursBeforeDeparture(), c.fareTotal(),
                c.chargeTotal(), c.refundTotal(), c.passengers().stream()
                        .map(l -> new BookingView.CancelledPassenger(l.ordinal(), l.statusBefore(), l.fare(), l.charge(),
                                l.refund(), l.rule()))
                        .toList());
    }

    private List<BookingView.Passenger> passengers(Booking b) {
        Map<Long, Integer> positions = b.getPassengers().stream().anyMatch(p -> "WL".equals(p.getStatus()))
                ? inventory.waitlistPositions(b.getId())
                : Map.of();
        return b.getPassengers().stream().map(p -> new BookingView.Passenger(p.getOrdinal(), p.getName(), p.getAge(),
                p.getGender(), p.getBerthPreference(), p.getBookedStatus(), p.getStatus(), p.getCoachCode(), p.getSeatNo(),
                p.getBerthType(), p.getRacNo(), p.getWlNo(), positions.get(p.getId()), p.getFare())).toList();
    }

    BookingView.Summary summary(Booking b, Instant now) {
        return new BookingView.Summary(b.getPublicRef(), b.getPnr(), b.getStatus(), holdActive(b, now),
                new BookingView.Train(b.getTrainNumber(), b.getTrainName()),
                new BookingView.Station(b.getBoardingCode(), b.getBoardingName()),
                new BookingView.Station(b.getDestinationCode(), b.getDestinationName()),
                b.getDepartureAt(), b.getTravelClass(), b.getPassengers().size(), b.getFareTotal(), b.getCreatedAt());
    }

    private static boolean holdActive(Booking b, Instant now) {
        return b.getStatus().holdsSeats() && b.getHoldExpiresAt() != null && b.getHoldExpiresAt().isAfter(now);
    }
}
