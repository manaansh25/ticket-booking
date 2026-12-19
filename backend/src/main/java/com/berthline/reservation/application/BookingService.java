package com.berthline.reservation.application;

import com.berthline.auth.AccountApi;
import com.berthline.fare.FareApi;
import com.berthline.fare.FareApi.FareQuote;
import com.berthline.fare.FareApi.FareRequest;
import com.berthline.inventory.InventoryApi;
import com.berthline.inventory.InventoryApi.JourneyRef;
import com.berthline.inventory.InventoryApi.Numbers;
import com.berthline.inventory.InventoryApi.RacPlace;
import com.berthline.inventory.InventoryApi.SeatClaim;
import com.berthline.inventory.InventoryApi.SeatRef;
import com.berthline.inventory.InventoryApi.WaitClaim;
import com.berthline.reservation.BookingEvents;
import com.berthline.reservation.domain.AllocationMode;
import com.berthline.reservation.domain.AutoAllocator;
import com.berthline.reservation.domain.Booking;
import com.berthline.reservation.domain.BookingPassenger;
import com.berthline.reservation.domain.BookingStatus;
import com.berthline.reservation.domain.ReservationError;
import com.berthline.reservation.infrastructure.BookingRepository;
import com.berthline.reservation.infrastructure.PnrGenerator;
import com.berthline.reservation.infrastructure.StatusHistoryStore;
import com.berthline.shared.error.ApiException;
import com.berthline.tatkal.TatkalApi;
import org.springframework.context.ApplicationEventPublisher;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Creates, confirms, releases and expires bookings. Every method runs inside a transaction started
 * by {@link BookingFacade} or {@link HoldExpiryService}.
 *
 * <p>Order of locks, the same everywhere so that transactions cannot deadlock each other: class/quota
 * row (automatic allocation only), then the booking row, then seat allocations in seat-id order.
 */
@Service
@EnableConfigurationProperties(BookingProperties.class)
public class BookingService {

    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    /** What one passenger gets: a confirmed seat, an RAC place, or a waiting-list number. */
    record Assignment(String status, SeatRef seat, int slot, Integer racNo, Integer wlNo) {

        static Assignment confirmed(SeatRef seat) {
            return new Assignment("CNF", seat, 1, null, null);
        }
    }

    /** The result of trying to confirm. EXPIRED means the holds had run out; the booking is now EXPIRED. */
    public enum ConfirmOutcome { CONFIRMED, EXPIRED }

    private final InventoryApi inventory;
    private final FareApi fares;
    private final TatkalApi tatkal;
    private final AccountApi accounts;
    private final BookingRepository bookings;
    private final StatusHistoryStore history;
    private final BookingViews views;
    private final BookingProperties properties;
    private final JsonMapper json;
    private final PnrGenerator pnrs;
    private final ApplicationEventPublisher events;

    BookingService(InventoryApi inventory, FareApi fares, TatkalApi tatkal, AccountApi accounts, BookingRepository bookings,
            StatusHistoryStore history, BookingViews views, BookingProperties properties, JsonMapper json,
            PnrGenerator pnrs, ApplicationEventPublisher events) {
        this.pnrs = pnrs;
        this.events = events;
        this.inventory = inventory;
        this.fares = fares;
        this.tatkal = tatkal;
        this.accounts = accounts;
        this.bookings = bookings;
        this.history = history;
        this.views = views;
        this.properties = properties;
        this.json = json;
    }

    // ---- create ----------------------------------------------------------------------------

    @Transactional(propagation = Propagation.MANDATORY)
    public BookingView create(long userId, BookingCommand cmd) {
        if (cmd.passengers().isEmpty() || cmd.passengers().size() > properties.maxPassengers()) {
            throw new ApiException(ReservationError.INVALID_SEATS,
                    "A booking can have 1 to " + properties.maxPassengers() + " passengers.");
        }
        boolean tatkal = "TATKAL".equals(cmd.quota());
        JourneyRef journey = inventory.journey(cmd.trainNumber(), cmd.fromCode(), cmd.toCode(), cmd.journeyDate())
                .orElseThrow(() -> new ApiException(ReservationError.JOURNEY_NOT_FOUND, "Train " + cmd.trainNumber()
                        + " does not run from " + cmd.fromCode() + " to " + cmd.toCode() + " on " + cmd.journeyDate() + "."));
        Instant now = inventory.databaseNow();
        if (tatkal) {
            requireTatkal(userId, journey, cmd);
        }
        requireBookable(journey, now, tatkal ? this.tatkal.opensAt(cmd.travelClass(), journey.originDate()) : journey.bookingOpensAt(), tatkal);
        if (inventory.capacity(journey.runId(), cmd.travelClass(), cmd.quota()) == 0) {
            throw new ApiException(ReservationError.CLASS_NOT_ON_TRAIN, "This train has no " + cmd.travelClass() + " seats in the "
                    + cmd.quota().toLowerCase() + " quota.");
        }

        List<Assignment> assignments = cmd.mode() == AllocationMode.MANUAL
                ? chosenSeats(journey, cmd).stream().map(Assignment::confirmed).toList()
                : allocate(journey, cmd);

        // RAC and waiting-list passengers pay the full fare (refunded if never confirmed; Phase 9).
        FareQuote quote = fares.quote(new FareRequest(cmd.travelClass(), cmd.quota(), journey.trainCategory(),
                journey.distanceKm(), cmd.journeyDate(), cmd.passengers().stream().map(BookingCommand.Passenger::age).toList()));
        Instant expiresAt = now.plus(properties.holdDuration());
        Booking booking = new Booking(userId, snapshot(journey, cmd), cmd.travelClass(), cmd.quota(), cmd.mode(),
                quote.total(), json.writeValueAsString(quote), expiresAt, now);
        for (int i = 0; i < cmd.passengers().size(); i++) {
            BookingCommand.Passenger p = cmd.passengers().get(i);
            Assignment a = assignments.get(i);
            SeatRef seat = a.seat();
            booking.addPassenger(p.name(), p.age(), p.gender(), p.berthPreference(), a.status(),
                    seat == null ? null : seat.coachCode(), seat == null ? null : seat.seatNo(),
                    seat == null ? null : seat.berthType(), a.racNo(), a.wlNo(), quote.passengers().get(i).total());
        }
        bookings.saveAndFlush(booking);

        List<SeatClaim> claims = new ArrayList<>();
        List<WaitClaim> waiting = new ArrayList<>();
        for (int i = 0; i < assignments.size(); i++) {
            Assignment a = assignments.get(i);
            long passengerId = booking.getPassengers().get(i).getId();
            if (a.seat() != null) {
                claims.add(new SeatClaim(a.seat().seatId(), passengerId, a.slot(), "RAC".equals(a.status())));
            } else {
                waiting.add(new WaitClaim(passengerId, a.wlNo()));
            }
        }
        if (!claims.isEmpty()) {
            inventory.hold(journey, cmd.quota(), booking.getId(), claims, expiresAt);
        }
        inventory.addToWaitlist(journey, cmd.travelClass(), cmd.quota(), booking.getId(), waiting);
        history.record(booking.getId(), null, BookingStatus.LOCKED.name(), "SEATS_HELD", userId, now);
        return views.detail(booking, now);
    }

    // ---- confirm, release, expire ------------------------------------------------------------

    /**
     * Confirms a booking whose holds are all still live. If any hold has run out, nothing is confirmed:
     * the booking expires instead and EXPIRED is returned (that change commits; the caller reports it).
     * Until payments exist (Phase 8) this is reached only through the simulated confirmation endpoint.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConfirmOutcome confirm(Booking booking, String reason, Long actorId) {
        if (!booking.getStatus().holdsSeats()) {
            throw new ApiException(ReservationError.BOOKING_NOT_CONFIRMABLE,
                    "This booking is " + booking.getStatus().name().toLowerCase() + " and cannot be confirmed.");
        }
        Instant now = inventory.databaseNow();
        if (booking.getStatus() == BookingStatus.LOCKED) {
            BookingStatus previous = booking.moveTo(BookingStatus.PAYMENT_PENDING, now);
            history.record(booking.getId(), previous.name(), BookingStatus.PAYMENT_PENDING.name(), reason, actorId, now);
        }
        long seated = booking.getPassengers().stream().filter(BookingPassenger::isSeated).count();
        int confirmed = inventory.confirm(booking.getId());
        if (confirmed != seated) {
            // At least one hold had expired: confirming only some passengers' seats is never allowed.
            expire(booking, "HOLD_EXPIRED_AT_CONFIRMATION", actorId, now);
            return ConfirmOutcome.EXPIRED;
        }
        BookingStatus previous = booking.moveTo(BookingStatus.CONFIRMED, now);
        booking.assignPnr(pnrs.next());
        bookings.flush();
        history.record(booking.getId(), previous.name(), BookingStatus.CONFIRMED.name(), reason, actorId, now);
        events.publishEvent(new BookingEvents.BookingConfirmed(booking.getId(), booking.getPublicRef(), booking.getUserId(),
                booking.getPnr(), booking.getTrainNumber(), booking.getTrainName(), booking.getJourneyDate(),
                booking.getBoardingCode(), booking.getDestinationCode()));
        return ConfirmOutcome.CONFIRMED;
    }

    /** After the change commits, waiting and RAC passengers of this class may move up into the freed places. */
    void seatsFreed(Booking booking) {
        events.publishEvent(new SeatsFreed(booking.getRunId(), booking.getTravelClass(), booking.getQuota()));
    }

    /** The simulated payment path: the owner confirms without paying. Only when enabled by configuration. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConfirmOutcome confirmWithoutPayment(long userId, UUID ref) {
        if (!properties.simulatedConfirmation()) {
            throw notFound(); // the endpoint does not exist where the feature is switched off
        }
        Booking booking = lockOwned(userId, ref);
        return confirm(booking, "SIMULATED_CONFIRMATION", userId);
    }

    /** Gives the held seats back. Allowed while the passenger has not started paying. */
    @Transactional(propagation = Propagation.MANDATORY)
    public BookingView release(long userId, UUID ref) {
        Booking booking = lockOwned(userId, ref);
        if (booking.getStatus() != BookingStatus.LOCKED) {
            throw new ApiException(ReservationError.BOOKING_NOT_RELEASABLE,
                    "This booking is " + booking.getStatus().name().toLowerCase() + "; only held seats can be released.");
        }
        Instant now = inventory.databaseNow();
        BookingStatus previous = booking.moveTo(BookingStatus.EXPIRED, now);
        inventory.release(booking.getId());
        bookings.flush();
        history.record(booking.getId(), previous.name(), BookingStatus.EXPIRED.name(), "RELEASED_BY_USER", userId, now);
        seatsFreed(booking);
        return views.detail(booking, now);
    }

    /** Expires an (already locked) booking and everything it holds. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void expire(Booking booking, String reason, Long actorId, Instant now) {
        BookingStatus previous = booking.moveTo(BookingStatus.EXPIRED, now);
        inventory.expire(booking.getId());
        bookings.flush();
        history.record(booking.getId(), previous.name(), BookingStatus.EXPIRED.name(), reason, actorId, now);
        seatsFreed(booking);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public BookingView view(UUID ref) {
        Booking booking = bookings.findByPublicRef(ref).orElseThrow(BookingService::notFound);
        return views.detail(booking, inventory.databaseNow());
    }

    static ApiException notFound() {
        return new ApiException(ReservationError.BOOKING_NOT_FOUND, "No such booking.");
    }

    private Booking lockOwned(long userId, UUID ref) {
        return bookings.findByPublicRefForUpdate(ref)
                .filter(b -> b.getUserId().equals(userId))
                .orElseThrow(BookingService::notFound);
    }

    // ---- choosing places -------------------------------------------------------------------

    private void requireBookable(JourneyRef journey, Instant now, Instant opensAt, boolean tatkal) {
        if (!"SCHEDULED".equals(journey.runStatus())) {
            throw new ApiException(ReservationError.RUN_NOT_BOOKABLE, "This train run is " + journey.runStatus().toLowerCase() + ".");
        }
        if (now.isBefore(opensAt)) {
            String when = opensAt.atZone(INDIA).toLocalDateTime() + " (India time).";
            throw tatkal
                    ? new ApiException(ReservationError.TATKAL_NOT_OPEN, "Tatkal booking for this train opens at " + when,
                            Map.of("opensAt", opensAt))
                    : new ApiException(ReservationError.BOOKING_NOT_OPEN, "Booking for this train opens at " + when);
        }
        if (!now.isBefore(journey.departure().atZone(INDIA).toInstant())) {
            throw new ApiException(ReservationError.TRAIN_DEPARTED, "This train has already left " + journey.fromName() + ".");
        }
    }

    /** Tatkal rules from the policy in force (simulation settings; see TatkalApi). */
    private void requireTatkal(long userId, JourneyRef journey, BookingCommand cmd) {
        TatkalApi.Policy policy = tatkal.policyFor(cmd.travelClass());
        if (!policy.active()) {
            throw new ApiException(ReservationError.QUOTA_NOT_AVAILABLE, "Tatkal booking is currently closed for this class.");
        }
        if (cmd.mode() != AllocationMode.AUTO) {
            throw new ApiException(ReservationError.TATKAL_AUTO_ONLY,
                    "Tatkal seats cannot be chosen on the seat map; they are allocated automatically.");
        }
        if (cmd.passengers().size() > policy.maxPassengers()) {
            throw new ApiException(ReservationError.INVALID_SEATS,
                    "A Tatkal booking can have at most " + policy.maxPassengers() + " passengers.");
        }
        if (policy.requiresVerifiedUser() && !accounts.isTatkalVerified(userId)) {
            throw new ApiException(ReservationError.TATKAL_NOT_ELIGIBLE,
                    "Tatkal booking currently needs a verified account.");
        }
    }

    /** The seats passengers picked, checked one by one; every problem is reported at once. */
    private List<SeatRef> chosenSeats(JourneyRef journey, BookingCommand cmd) {
        List<String> issues = new ArrayList<>();
        Set<String> labels = new HashSet<>();
        for (BookingCommand.Passenger p : cmd.passengers()) {
            if (p.coachCode() == null || p.seatNo() == null) {
                issues.add("Passenger " + p.name() + ": choose a seat, or book with automatic allocation.");
            } else if (!labels.add(p.coachCode() + "-" + p.seatNo())) {
                issues.add("Seat " + p.coachCode() + "-" + p.seatNo() + " is chosen twice.");
            }
        }
        if (!issues.isEmpty()) {
            throw new ApiException(ReservationError.INVALID_SEATS, "Check the chosen seats.", Map.of("issues", issues));
        }
        Map<String, SeatRef> found = inventory.seatsByLabel(journey.runId(),
                        cmd.passengers().stream().map(BookingCommand.Passenger::coachCode).toList(),
                        cmd.passengers().stream().map(BookingCommand.Passenger::seatNo).toList())
                .stream().collect(Collectors.toMap(SeatRef::label, Function.identity()));
        List<SeatRef> seats = new ArrayList<>();
        for (BookingCommand.Passenger p : cmd.passengers()) {
            String label = p.coachCode() + "-" + p.seatNo();
            SeatRef seat = found.get(label);
            if (seat == null) {
                issues.add("Seat " + label + " does not exist on this train.");
            } else if (!seat.travelClass().equals(cmd.travelClass())) {
                issues.add("Seat " + label + " is in class " + seat.travelClass() + ", not " + cmd.travelClass() + ".");
            } else if (!seat.quota().equals(cmd.quota())) {
                issues.add("Seat " + label + " belongs to the " + seat.quota().toLowerCase() + " quota.");
            } else if (seat.racBerth()) {
                issues.add("Seat " + label + " is an RAC berth and cannot be chosen.");
            }
            seats.add(seat);
        }
        if (!issues.isEmpty()) {
            throw new ApiException(ReservationError.INVALID_SEATS, "Check the chosen seats.", Map.of("issues", issues));
        }
        return seats;
    }

    /**
     * Automatic allocation, one allocator per class and quota at a time (the lock lasts until commit).
     * Passengers get confirmed seats while they last, in passenger order, then RAC places, then
     * waiting-list numbers up to the limit. With {@code confirmedOnly}, anything short of all confirmed is refused.
     */
    private List<Assignment> allocate(JourneyRef journey, BookingCommand cmd) {
        if (cmd.passengers().stream().anyMatch(BookingCommand.Passenger::hasSeat)) {
            throw new ApiException(ReservationError.INVALID_SEATS,
                    "Seats are chosen by the system in automatic allocation; leave them out or use manual selection.");
        }
        long run = journey.runId();
        inventory.lockClassQuota(run, cmd.travelClass(), cmd.quota());
        List<SeatRef> free = inventory.freeSeats(run, cmd.travelClass(), cmd.quota(), journey.fromSeq(), journey.toSeq());
        List<AutoAllocator.Traveller> travellers = cmd.passengers().stream()
                .map(p -> new AutoAllocator.Traveller(p.age(), p.berthPreference())).toList();
        int n = travellers.size();
        int confirmedCount = Math.min(free.size(), n);
        if (cmd.confirmedOnly() && confirmedCount < n) {
            throw new ApiException(ReservationError.NOT_ENOUGH_SEATS, "Only " + free.size() + " confirmed seat(s) are free in "
                    + cmd.travelClass() + " for this journey.", Map.of("available", free.size()));
        }

        List<Assignment> result = new ArrayList<>();
        AutoAllocator.choose(free, travellers.subList(0, confirmedCount)).orElseThrow()
                .forEach(seat -> result.add(Assignment.confirmed(seat)));
        if (confirmedCount == n) {
            return result;
        }

        List<RacPlace> racPlaces = inventory.freeRacPlaces(run, cmd.travelClass(), cmd.quota(), journey.fromSeq(), journey.toSeq());
        int racCount = Math.min(racPlaces.size(), n - confirmedCount);
        int wlCount = n - confirmedCount - racCount;
        int waiting = inventory.waitingCount(run, cmd.travelClass(), cmd.quota());
        if (wlCount > 0 && waiting + wlCount > properties.waitlistLimit()) {
            throw new ApiException(ReservationError.NOT_ENOUGH_SEATS, "No seats, RAC places or waiting-list places are left in "
                    + cmd.travelClass() + " for this journey.", Map.of("available", free.size()));
        }
        Numbers numbers = inventory.takeNumbers(run, cmd.travelClass(), cmd.quota(), racCount, wlCount);
        for (int i = 0; i < racCount; i++) {
            RacPlace place = racPlaces.get(i);
            result.add(new Assignment("RAC", place.seat(), place.slot(), numbers.firstRac() + i, null));
        }
        for (int i = 0; i < wlCount; i++) {
            result.add(new Assignment("WL", null, 0, null, numbers.firstWl() + i));
        }
        return result;
    }

    private static Booking.JourneySnapshot snapshot(JourneyRef j, BookingCommand cmd) {
        return new Booking.JourneySnapshot(j.runId(), j.fromSeq(), j.toSeq(), j.fromStationId(), j.toStationId(),
                j.trainNumber(), j.trainName(), j.fromCode(), j.fromName(), j.toCode(), j.toName(), j.departure(),
                j.arrival(), cmd.journeyDate());
    }
}
