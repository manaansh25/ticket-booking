package com.berthline.inventory.application;

import com.berthline.inventory.domain.InventoryError;
import com.berthline.inventory.domain.SeatState;
import com.berthline.inventory.infrastructure.AvailabilityCache;
import com.berthline.inventory.infrastructure.InventoryQueries;
import com.berthline.inventory.infrastructure.SeatEventStream;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import com.berthline.inventory.infrastructure.InventoryQueries.Journey;
import com.berthline.inventory.infrastructure.InventoryQueries.SeatRow;
import com.berthline.shared.error.ApiException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public, read-only availability for a journey segment. Counts are a snapshot: the booking step
 * re-checks everything under the database's constraints, so a seat shown free can still be taken.
 */
@Service
public class AvailabilityService {

    public enum ClassStatus {
        /** Confirmed seats are free for the whole segment. */
        AVAILABLE,
        /** No confirmed seat, but RAC places are free (shared side lower berths). */
        RAC,
        /** Neither: a booking would join the waiting list ({@code waitlisted} are already waiting). */
        WAITLIST
    }

    public record Station(String code, String name) {
    }

    public record JourneyInfo(long runId, String trainNumber, String trainName, LocalDate trainStartDate, String runStatus,
            Station from, Station to, LocalDateTime departure, LocalDateTime arrival, int fromSeq, int toSeq) {
    }

    public record ClassAvailability(String travelClass, ClassStatus status, int available, int racAvailable, int capacity,
            int waitlisted) {
    }

    public record Availability(JourneyInfo journey, String quota, List<ClassAvailability> classes) {
    }

    public record CoachAvailability(int position, String coachCode, String travelClass, int available, int inQuota) {
    }

    public record CoachStrip(JourneyInfo journey, String quota, List<CoachAvailability> coaches) {
    }

    /** {@code racPlacesFree} is only meaningful for RAC berths (0 to 2). */
    public record SeatView(long seatId, int seatNo, String berthType, Integer bayNo, String cabinCode, int gridRow,
            int gridCol, SeatState state, int racPlacesFree) {
    }

    public record SeatMap(JourneyInfo journey, String quota, String coachCode, String travelClass, int gridRows,
            int gridCols, List<SeatView> seats) {
    }

    private final InventoryQueries queries;
    private final AvailabilityCache cache;
    private final SeatEventStream stream;

    AvailabilityService(InventoryQueries queries, AvailabilityCache cache, SeatEventStream stream) {
        this.queries = queries;
        this.cache = cache;
        this.stream = stream;
    }

    /** A live stream of "seats-changed" events for one run; the page reloads its seat map on each. */
    public SseEmitter events(long runId) {
        if (!queries.runExists(runId)) {
            throw new ApiException(InventoryError.RUN_NOT_FOUND, "No train run with this id.");
        }
        return stream.subscribe(runId).orElseThrow(() -> new ApiException(InventoryError.TOO_MANY_LISTENERS,
                "Live updates are busy right now; the seat map will refresh every few seconds instead."));
    }

    @Transactional(readOnly = true)
    public Availability forJourney(String trainNumber, String fromCode, String toCode, LocalDate journeyDate, String quota) {
        Journey journey = queries.journey(trainNumber.strip(), code(fromCode), code(toCode), journeyDate)
                .orElseThrow(() -> new ApiException(InventoryError.JOURNEY_NOT_FOUND, "Train " + trainNumber
                        + " has no run from " + code(fromCode) + " to " + code(toCode) + " on " + journeyDate
                        + ". Runs exist only for dates inside the booking window."));
        List<InventoryQueries.ClassCount> counts = cache.get(journey.runId(), quota, journey.fromSeq(), journey.toSeq())
                .orElseGet(() -> {
                    List<InventoryQueries.ClassCount> fresh = queries.classCounts(journey.runId(), journey.fromSeq(), journey.toSeq(), quota);
                    cache.put(journey.runId(), quota, journey.fromSeq(), journey.toSeq(), fresh);
                    return fresh;
                });
        List<ClassAvailability> classes = counts.stream()
                .map(c -> new ClassAvailability(c.travelClass(), status(c.available(), c.racAvailable()), c.available(),
                        c.racAvailable(), c.capacity(), c.waiting()))
                .toList();
        return new Availability(info(journey), quota, classes);
    }

    @Transactional(readOnly = true)
    public CoachStrip coaches(long runId, String fromCode, String toCode, String quota, String travelClass) {
        Journey journey = journey(runId, fromCode, toCode);
        List<CoachAvailability> coaches = queries.coachCounts(runId, journey.fromSeq(), journey.toSeq(), quota,
                        travelClass == null || travelClass.isBlank() ? null : travelClass.strip().toUpperCase(Locale.ROOT))
                .stream()
                .map(c -> new CoachAvailability(c.position(), c.coachCode(), c.travelClass(), c.available(), c.inQuota()))
                .toList();
        return new CoachStrip(info(journey), quota, coaches);
    }

    @Transactional(readOnly = true)
    public SeatMap seatMap(long runId, String coachCode, String fromCode, String toCode, String quota) {
        Journey journey = journey(runId, fromCode, toCode);
        String coach = code(coachCode);
        InventoryQueries.CoachInfo info = queries.coach(runId, coach)
                .orElseThrow(() -> new ApiException(InventoryError.COACH_NOT_FOUND, "This run has no coach " + coach + "."));
        List<SeatView> seats = queries.seats(runId, coach, journey.fromSeq(), journey.toSeq()).stream()
                .map(s -> seat(s, quota)).toList();
        return new SeatMap(info(journey), quota, info.coachCode(), info.travelClass(), info.gridRows(), info.gridCols(), seats);
    }

    private Journey journey(long runId, String fromCode, String toCode) {
        if (!queries.runExists(runId)) {
            throw new ApiException(InventoryError.RUN_NOT_FOUND, "No train run with this id.");
        }
        return queries.journey(runId, code(fromCode), code(toCode))
                .orElseThrow(() -> new ApiException(InventoryError.JOURNEY_NOT_FOUND, "This run does not go from "
                        + code(fromCode) + " to " + code(toCode) + "."));
    }

    static SeatState state(SeatRow s, String quota) {
        if (!s.quota().equals(quota)) {
            return SeatState.OTHER_QUOTA;
        }
        if (s.racBerth()) {
            return SeatState.RAC_BERTH;
        }
        if (s.booked()) {
            return SeatState.BOOKED;
        }
        return s.held() ? SeatState.HELD : SeatState.AVAILABLE;
    }

    private static SeatView seat(SeatRow s, String quota) {
        SeatState state = state(s, quota);
        int racFree = state == SeatState.RAC_BERTH ? Math.max(0, 2 - s.takenRacPlaces()) : 0;
        return new SeatView(s.seatId(), s.seatNo(), s.berthType(), s.bayNo(), s.cabinCode(), s.gridRow(), s.gridCol(),
                state, racFree);
    }

    private static ClassStatus status(int available, int racAvailable) {
        if (available > 0) {
            return ClassStatus.AVAILABLE;
        }
        return racAvailable > 0 ? ClassStatus.RAC : ClassStatus.WAITLIST;
    }

    private static JourneyInfo info(Journey j) {
        return new JourneyInfo(j.runId(), j.trainNumber(), j.trainName(), j.originDate(), j.runStatus(),
                new Station(j.fromCode(), j.fromName()), new Station(j.toCode(), j.toName()),
                j.originDate().plusDays(j.departureDay()).atTime(j.departureTime()),
                j.originDate().plusDays(j.arrivalDay()).atTime(j.arrivalTime()), j.fromSeq(), j.toSeq());
    }

    private static String code(String text) {
        return text.strip().toUpperCase(Locale.ROOT);
    }
}
