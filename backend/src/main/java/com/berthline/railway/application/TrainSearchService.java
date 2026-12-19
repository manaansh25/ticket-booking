package com.berthline.railway.application;

import com.berthline.railway.domain.RailwayError;
import com.berthline.railway.domain.RouteVersion;
import com.berthline.railway.domain.RunningDays;
import com.berthline.railway.domain.Train;
import com.berthline.railway.domain.TrainCategory;
import com.berthline.railway.infrastructure.PublicRailwayQueries;
import com.berthline.railway.infrastructure.PublicRailwayQueries.SearchRow;
import com.berthline.railway.infrastructure.PublicRailwayQueries.SourceRow;
import com.berthline.railway.infrastructure.PublicRailwayQueries.StationRow;
import com.berthline.railway.infrastructure.RouteVersionRepository;
import com.berthline.railway.infrastructure.TrainRepository;
import com.berthline.shared.error.ApiException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Public train search and train details. Times are local station times in India. */
@Service
public class TrainSearchService {

    public enum SortBy { DEPARTURE, ARRIVAL, DURATION }

    public record StationRef(String code, String name) {
    }

    public record StationSuggestion(String code, String name, String state) {
    }

    public record Source(String name, String url, String license, String notes) {
        static Source of(SourceRow row) {
            return new Source(row.name(), row.url(), row.license(), row.notes());
        }
    }

    /**
     * One train for the searched journey. {@code trainStartDate} is when it leaves its origin, which differs
     * from the journey date for stations reached overnight. The two flags say which facts are estimates.
     */
    public record TrainOption(String trainNumber, String trainName, TrainCategory category, long routeId,
            LocalDateTime departure, LocalDateTime arrival, long durationMinutes, int distanceKm,
            LocalDate trainStartDate, List<DayOfWeek> runningDays, boolean distanceEstimated,
            boolean runningDaysAssumed) {
    }

    public record SearchResult(StationRef from, StationRef to, LocalDate date, List<TrainOption> trains,
            List<Source> sources) {
    }

    public record Timetable(long routeId, LocalDate effectiveFrom, LocalDate effectiveTo, List<DayOfWeek> runningDays,
            boolean distancesEstimated, boolean runningDaysAssumed, List<RouteView.Stop> stops, Source source) {
    }

    public record TrainDetails(String number, String name, TrainCategory category, LocalDate date, Timetable timetable) {
    }

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final PublicRailwayQueries queries;
    private final TrainRepository trains;
    private final RouteVersionRepository routes;
    private final SearchProperties properties;
    private final Clock clock;

    TrainSearchService(PublicRailwayQueries queries, TrainRepository trains, RouteVersionRepository routes,
            SearchProperties properties, Clock clock) {
        this.queries = queries;
        this.trains = trains;
        this.routes = routes;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<StationSuggestion> suggestStations(String query, int limit) {
        return queries.suggestStations(query, limit).stream()
                .map(s -> new StationSuggestion(s.code(), s.name(), s.state())).toList();
    }

    @Transactional(readOnly = true)
    public SearchResult search(String fromCode, String toCode, LocalDate date, Set<TrainCategory> categories,
            LocalTime departAfter, LocalTime departBefore, SortBy sortBy) {
        String from = fromCode.strip().toUpperCase(Locale.ROOT);
        String to = toCode.strip().toUpperCase(Locale.ROOT);
        if (from.equals(to)) {
            throw new ApiException(RailwayError.SEARCH_INVALID, "Choose two different stations.");
        }
        LocalDate today = LocalDate.now(clock.withZone(INDIA));
        if (date.isBefore(today) || date.isAfter(today.plusDays(properties.maxDaysAhead()))) {
            throw new ApiException(RailwayError.SEARCH_INVALID, "Choose a date from today up to "
                    + properties.maxDaysAhead() + " days ahead.");
        }
        StationRow origin = queries.activeStation(from).orElse(null);
        StationRow destination = queries.activeStation(to).orElse(null);
        List<String> unknown = new ArrayList<>();
        if (origin == null) {
            unknown.add(from);
        }
        if (destination == null) {
            unknown.add(to);
        }
        if (!unknown.isEmpty()) {
            throw new ApiException(RailwayError.UNKNOWN_STATION, "No station with code " + String.join(" or ", unknown) + ".",
                    Map.of("stationCodes", unknown));
        }

        List<SearchRow> rows = queries.search(origin.id(), destination.id(), date);
        List<TrainOption> options = rows.stream()
                .map(TrainSearchService::toOption)
                .filter(o -> categories == null || categories.isEmpty() || categories.contains(o.category()))
                .filter(o -> departAfter == null || !o.departure().toLocalTime().isBefore(departAfter))
                .filter(o -> departBefore == null || !o.departure().toLocalTime().isAfter(departBefore))
                .sorted(comparator(sortBy))
                .toList();
        List<Long> sourceIds = rows.stream()
                .map(SearchRow::sourceId).filter(Objects::nonNull).distinct().toList();

        return new SearchResult(new StationRef(origin.code(), origin.name()),
                new StationRef(destination.code(), destination.name()), date, options,
                queries.sources(sourceIds).stream().map(Source::of).toList());
    }

    @Transactional(readOnly = true)
    public TrainDetails details(String number, LocalDate date) {
        Train train = trains.findByNumber(number.strip()).filter(Train::isActive)
                .orElseThrow(() -> new ApiException(RailwayError.TRAIN_NOT_FOUND, "No train with number " + number + "."));
        LocalDate on = date != null ? date : LocalDate.now(clock.withZone(INDIA));
        Timetable timetable = queries.publishedRouteOn(train.getNumber(), on)
                .flatMap(routes::findWithStops)
                .map(this::timetable)
                .orElse(null);
        return new TrainDetails(train.getNumber(), train.getName(), train.getCategory(), on, timetable);
    }

    private Timetable timetable(RouteVersion v) {
        Source source = v.getSourceId() == null ? null
                : queries.sources(List.of(v.getSourceId())).stream().findFirst().map(Source::of).orElse(null);
        return new Timetable(v.getId(), v.getEffectiveFrom(), v.getEffectiveTo(), RunningDays.toDays(v.getRunningDays()),
                v.isDistancesEstimated(), v.isRunningDaysAssumed(),
                v.getStops().stream().map(RouteView.Stop::of).toList(), source);
    }

    private static TrainOption toOption(SearchRow r) {
        LocalDateTime departure = r.originDate().plusDays(r.departureDay()).atTime(r.departureTime());
        LocalDateTime arrival = r.originDate().plusDays(r.arrivalDay()).atTime(r.arrivalTime());
        return new TrainOption(r.trainNumber(), r.trainName(), TrainCategory.valueOf(r.category()), r.routeId(),
                departure, arrival, Duration.between(departure, arrival).toMinutes(), r.toKm() - r.fromKm(),
                r.originDate(), RunningDays.toDays(r.runningDays()), r.distancesEstimated(), r.runningDaysAssumed());
    }

    private static Comparator<TrainOption> comparator(SortBy sortBy) {
        Comparator<TrainOption> byDeparture = Comparator.comparing(TrainOption::departure);
        return switch (sortBy == null ? SortBy.DEPARTURE : sortBy) {
            case DEPARTURE -> byDeparture.thenComparing(TrainOption::trainNumber);
            case ARRIVAL -> Comparator.comparing(TrainOption::arrival).thenComparing(byDeparture);
            case DURATION -> Comparator.comparingLong(TrainOption::durationMinutes).thenComparing(byDeparture);
        };
    }
}
