package com.berthline.railway.application;

import com.berthline.railway.domain.RailwayError;
import com.berthline.railway.domain.RouteRules;
import com.berthline.railway.domain.RouteSnapshot;
import com.berthline.railway.domain.RouteStatus;
import com.berthline.railway.domain.RouteStop;
import com.berthline.railway.domain.RouteVersion;
import com.berthline.railway.domain.RunningDays;
import com.berthline.railway.domain.Station;
import com.berthline.railway.domain.StopDraft;
import com.berthline.railway.domain.Train;
import com.berthline.railway.infrastructure.RouteVersionRepository;
import com.berthline.railway.infrastructure.StationRepository;
import com.berthline.railway.infrastructure.TrainRepository;
import com.berthline.shared.audit.AuditService;
import com.berthline.shared.error.ApiException;
import com.berthline.shared.error.CommonError;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Timetable lifecycle: draft (edit freely) -> published (in service, immutable) -> retired (history).
 * A change to a published timetable is made by copying it into a new draft.
 */
@Service
public class RouteAdminService {

    private final RouteVersionRepository routes;
    private final TrainRepository trains;
    private final StationRepository stations;
    private final AuditService audit;
    private final Clock clock;

    RouteAdminService(RouteVersionRepository routes, TrainRepository trains, StationRepository stations,
            AuditService audit, Clock clock) {
        this.routes = routes;
        this.trains = trains;
        this.stations = stations;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public RouteView createDraft(long trainId, Collection<DayOfWeek> runningDays, LocalDate effectiveFrom,
            LocalDate effectiveTo, Long copyFromRouteId) {
        requireDateOrder(effectiveFrom, effectiveTo);
        // Locking the train makes "highest number + 1" safe when two admins create drafts at once.
        Train train = trains.findByIdForUpdate(trainId)
                .orElseThrow(() -> new ApiException(RailwayError.TRAIN_NOT_FOUND, "No train with this id."));
        RouteVersion draft = new RouteVersion(trainId, routes.maxVersionNo(trainId) + 1,
                RunningDays.of(runningDays), effectiveFrom, effectiveTo, clock.instant());
        routes.save(draft);
        if (copyFromRouteId != null) {
            RouteVersion source = load(copyFromRouteId);
            if (!source.getTrainId().equals(trainId)) {
                throw new ApiException(CommonError.BAD_REQUEST, "You can only copy a timetable of the same train.");
            }
            draft.addStops(source.stopDrafts(), stationsOf(source), source.isDistancesEstimated());
        }
        routes.flush();
        audit.record("ROUTE_CREATED", "ROUTE", draft.getId(), null, RouteSnapshot.of(draft));
        return RouteView.of(draft, train, RouteRules.check(draft.stopDrafts()));
    }

    @Transactional
    public RouteView saveDraft(long routeId, int expectedVersion, Collection<DayOfWeek> runningDays,
            LocalDate effectiveFrom, LocalDate effectiveTo, List<StopDraft> stops) {
        requireDateOrder(effectiveFrom, effectiveTo);
        RouteVersion route = loadForChange(routeId, expectedVersion, RouteStatus.DRAFT);
        Map<String, Station> stationsByCode = resolveStations(stops);
        RouteSnapshot before = RouteSnapshot.of(route);

        route.changeSchedule(RunningDays.of(runningDays), effectiveFrom, effectiveTo, clock.instant());
        route.clearStops(clock.instant());
        routes.flush(); // delete the old stops before inserting the new ones (unique position per route)
        route.addStops(stops, stationsByCode, false);
        routes.flush();

        audit.record("ROUTE_UPDATED", "ROUTE", routeId, before, RouteSnapshot.of(route));
        return view(route);
    }

    @Transactional
    public RouteView publish(long routeId, int expectedVersion) {
        RouteVersion route = loadForChange(routeId, expectedVersion, RouteStatus.DRAFT);
        Train train = trains.findById(route.getTrainId()).orElseThrow();
        List<String> issues = publishIssues(route, train);
        if (!issues.isEmpty()) {
            throw new ApiException(RailwayError.ROUTE_INVALID,
                    "Fix these problems before publishing.", Map.of("issues", issues));
        }
        RouteSnapshot before = RouteSnapshot.of(route);
        route.publish(clock.instant());
        try {
            routes.flush(); // the database refuses overlapping published timetables of one train
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(RailwayError.ROUTE_OVERLAPS_PUBLISHED,
                    "Another published timetable of this train covers some of these dates. "
                            + "Retire it or change the dates first.");
        }
        audit.record("ROUTE_PUBLISHED", "ROUTE", routeId, before, RouteSnapshot.of(route));
        return RouteView.of(route, train, List.of());
    }

    @Transactional
    public RouteView retire(long routeId, int expectedVersion) {
        RouteVersion route = loadForChange(routeId, expectedVersion, RouteStatus.PUBLISHED);
        RouteSnapshot before = RouteSnapshot.of(route);
        route.retire(clock.instant());
        routes.flush();
        audit.record("ROUTE_RETIRED", "ROUTE", routeId, before, RouteSnapshot.of(route));
        return view(route);
    }

    @Transactional
    public void deleteDraft(long routeId) {
        RouteVersion route = load(routeId);
        if (route.getStatus() != RouteStatus.DRAFT) {
            throw new ApiException(RailwayError.ROUTE_NOT_EDITABLE,
                    "Only drafts can be deleted. Retire a published timetable instead.");
        }
        RouteSnapshot before = RouteSnapshot.of(route);
        routes.delete(route);
        routes.flush();
        audit.record("ROUTE_DELETED", "ROUTE", routeId, before, null);
    }

    @Transactional(readOnly = true)
    public RouteView get(long routeId) {
        return view(load(routeId));
    }

    @Transactional(readOnly = true)
    public List<RouteView.Summary> listForTrain(long trainId) {
        if (!trains.existsById(trainId)) {
            throw new ApiException(RailwayError.TRAIN_NOT_FOUND, "No train with this id.");
        }
        return routes.findByTrainIdOrderByVersionNoDesc(trainId).stream().map(RouteView.Summary::of).toList();
    }

    private RouteView view(RouteVersion route) {
        Train train = trains.findById(route.getTrainId()).orElseThrow();
        List<String> issues = route.getStatus() == RouteStatus.DRAFT ? publishIssues(route, train) : List.of();
        return RouteView.of(route, train, issues);
    }

    /** Everything that would stop this draft from being published. */
    private static List<String> publishIssues(RouteVersion route, Train train) {
        List<String> issues = new ArrayList<>(RouteRules.check(route.stopDrafts()));
        if (route.getRunningDays() == 0) {
            issues.add("Choose at least one running day.");
        }
        if (!train.isActive()) {
            issues.add("The train is inactive.");
        }
        route.getStops().stream()
                .map(RouteStop::getStation)
                .filter(station -> !station.isActive())
                .forEach(station -> issues.add("Station " + station.getCode() + " is inactive."));
        return issues;
    }

    private RouteVersion loadForChange(long routeId, int expectedVersion, RouteStatus requiredStatus) {
        RouteVersion route = load(routeId);
        if (route.getVersion() != expectedVersion) {
            throw StationAdminService.changedByAnotherAdmin();
        }
        if (route.getStatus() != requiredStatus) {
            throw new ApiException(RailwayError.ROUTE_NOT_EDITABLE,
                    "This timetable is " + route.getStatus().name().toLowerCase()
                            + "; the action needs it to be " + requiredStatus.name().toLowerCase() + ".");
        }
        return route;
    }

    private RouteVersion load(long routeId) {
        return routes.findWithStops(routeId)
                .orElseThrow(() -> new ApiException(RailwayError.ROUTE_NOT_FOUND, "No timetable with this id."));
    }

    private Map<String, Station> resolveStations(List<StopDraft> stops) {
        List<String> codes = stops.stream().map(StopDraft::stationCode).distinct().toList();
        Map<String, Station> found = stations.findByCodeIn(codes).stream()
                .collect(Collectors.toMap(Station::getCode, Function.identity()));
        List<String> unknown = codes.stream().filter(code -> !found.containsKey(code)).toList();
        if (!unknown.isEmpty()) {
            throw new ApiException(RailwayError.UNKNOWN_STATION,
                    "These station codes do not exist: " + String.join(", ", unknown) + ".",
                    Map.of("stationCodes", unknown));
        }
        return found;
    }

    private static Map<String, Station> stationsOf(RouteVersion route) {
        return route.getStops().stream().map(RouteStop::getStation)
                .collect(Collectors.toMap(Station::getCode, Function.identity(), (a, b) -> a));
    }

    private static void requireDateOrder(LocalDate from, LocalDate to) {
        if (to != null && to.isBefore(from)) {
            throw new ApiException(CommonError.VALIDATION_FAILED, "The end date is before the start date.");
        }
    }
}
