package com.berthline.railway.application;

import com.berthline.railway.domain.RouteRules;
import com.berthline.railway.domain.StopDraft;
import com.berthline.railway.domain.TrainCategory;
import com.berthline.railway.infrastructure.datameet.DatameetDataset;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns the raw datameet files into rows we are willing to store, and says why everything else
 * was left out. Pure logic: no database, so it is fast to test and can run as a dry run.
 *
 * <p>How the source is interpreted (checked against the data, see docs/data-sources.md):
 * <ul>
 *   <li>{@code day} is the day the train reaches that stop, counted from 1.</li>
 *   <li>An intermediate row with no times is a point passed untimed and is dropped.</li>
 *   <li>A row whose arrival equals its departure is a point the train passes without stopping.
 *       Those points are used to estimate distances, then dropped: passengers cannot board there.</li>
 *   <li>Per-stop distances are not in the data. They are estimated from straight-line distances
 *       between station coordinates (time between points where coordinates are missing), scaled so
 *       the last stop matches the train's published total distance.</li>
 *   <li>Running days are not in the data, so every train is assumed to run daily. Both estimates are
 *       flagged on the stored timetable and shown to users.</li>
 * </ul>
 */
public final class DatameetImportPlanner {

    private static final Pattern STATION_CODE = Pattern.compile("^[A-Z0-9]{2,8}$");
    private static final Pattern TRAIN_NUMBER = Pattern.compile("^[0-9]{4,5}$");
    private static final int MAX_LISTED_PROBLEMS = 500;
    private static final double EARTH_RADIUS_KM = 6371.0;

    public record StationRow(String code, String name, String state, BigDecimal latitude, BigDecimal longitude) {
    }

    public record TrainRow(String number, String name, TrainCategory category) {
    }

    public record RoutePlan(String trainNumber, List<StopDraft> stops) {
    }

    /**
     * @param counts   totals, always complete
     * @param reasons  how many items were rejected for each reason, always complete
     * @param problems the first {@value #MAX_LISTED_PROBLEMS} individual rejections, for reading
     */
    public record ImportPlan(List<StationRow> stations, List<TrainRow> trains, List<RoutePlan> routes,
            Map<String, Integer> counts, Map<String, Integer> reasons, List<String> problems) {
    }

    private final Map<String, Integer> counts = new LinkedHashMap<>();
    private final Map<String, Integer> reasons = new LinkedHashMap<>();
    private final List<String> problems = new ArrayList<>();

    private DatameetImportPlanner() {
    }

    public static ImportPlan plan(DatameetDataset data) {
        return new DatameetImportPlanner().build(data);
    }

    private ImportPlan build(DatameetDataset data) {
        Map<String, StationRow> stations = acceptStations(data.stations());
        Map<String, DatameetDataset.Train> trains = acceptTrains(data.trains());

        Map<String, List<DatameetDataset.Stop>> rowsByTrain = new HashMap<>();
        for (DatameetDataset.Stop row : data.stops()) {
            rowsByTrain.computeIfAbsent(row.trainNumber(), k -> new ArrayList<>()).add(row);
        }
        count("timetableRowsRead", data.stops().size());

        List<RoutePlan> routes = new ArrayList<>();
        List<TrainRow> trainRows = new ArrayList<>();
        for (DatameetDataset.Train train : trains.values()) {
            List<DatameetDataset.Stop> rows = rowsByTrain.getOrDefault(train.number(), List.of());
            RoutePlan route = buildRoute(train, rows, stations);
            if (route != null) {
                routes.add(route);
                trainRows.add(new TrainRow(train.number(), train.name().strip(), category(train.type())));
            }
        }
        count("trainsAccepted", trainRows.size());
        count("timetablesAccepted", routes.size());
        count("haltsKept", routes.stream().mapToInt(r -> r.stops().size()).sum());

        return new ImportPlan(List.copyOf(stations.values()), trainRows, routes,
                Collections.unmodifiableMap(counts), Collections.unmodifiableMap(reasons), List.copyOf(problems));
    }

    // ---- stations -------------------------------------------------------------------------

    private Map<String, StationRow> acceptStations(List<DatameetDataset.Station> raw) {
        count("stationsRead", raw.size());
        Map<String, StationRow> accepted = new LinkedHashMap<>();
        for (DatameetDataset.Station s : raw) {
            String code = s.code() == null ? "" : s.code().strip().toUpperCase(Locale.ROOT);
            String label = "Station " + (code.isEmpty() ? "(no code)" : code);
            if (!STATION_CODE.matcher(code).matches()) {
                reject("station: code is not 2 to 8 letters or digits", label + ": code is not 2 to 8 letters or digits.");
                continue;
            }
            if (s.name() == null || s.name().isBlank() || s.name().strip().length() > 100) {
                reject("station: missing or over-long name", label + ": missing or over-long name.");
                continue;
            }
            if (accepted.containsKey(code)) {
                reject("station: duplicate code", label + ": appears more than once; the first entry is kept.");
                continue;
            }
            BigDecimal lat = coordinate(s.latitude(), 90);
            BigDecimal lng = coordinate(s.longitude(), 180);
            if (lat == null || lng == null) {
                lat = null;
                lng = null;
                count("stationsWithoutCoordinates", 1);
            }
            String state = s.state() == null || s.state().isBlank() || s.state().strip().length() > 60
                    ? null : s.state().strip();
            accepted.put(code, new StationRow(code, s.name().strip(), state, lat, lng));
        }
        count("stationsAccepted", accepted.size());
        return accepted;
    }

    private static BigDecimal coordinate(Double value, int limit) {
        if (value == null || value.isNaN() || Math.abs(value) > limit) {
            return null;
        }
        return BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP);
    }

    // ---- trains ---------------------------------------------------------------------------

    private Map<String, DatameetDataset.Train> acceptTrains(List<DatameetDataset.Train> raw) {
        count("trainsRead", raw.size());
        Map<String, DatameetDataset.Train> accepted = new LinkedHashMap<>();
        for (DatameetDataset.Train t : raw) {
            String number = t.number() == null ? "" : t.number().strip();
            String label = "Train " + (number.isEmpty() ? "(no number)" : number);
            if (!TRAIN_NUMBER.matcher(number).matches()) {
                reject("train: number is not 4 or 5 digits", label + ": number is not 4 or 5 digits.");
                continue;
            }
            if (t.name() == null || t.name().isBlank() || t.name().strip().length() > 100) {
                reject("train: missing or over-long name", label + ": missing or over-long name.");
                continue;
            }
            if (accepted.containsKey(number)) {
                reject("train: duplicate number", label + ": appears more than once; the first entry is kept.");
                continue;
            }
            accepted.put(number, new DatameetDataset.Train(number, t.name(), t.type(), t.distance()));
        }
        return accepted;
    }

    static TrainCategory category(String type) {
        if (type == null) {
            return TrainCategory.OTHER;
        }
        return switch (type.strip()) {
            case "SF" -> TrainCategory.SUPERFAST;
            case "Raj" -> TrainCategory.RAJDHANI;
            case "Shtb", "JShtb" -> TrainCategory.SHATABDI;
            case "Drnt" -> TrainCategory.DURONTO;
            case "Mail" -> TrainCategory.MAIL_EXPRESS;
            case "Exp" -> TrainCategory.EXPRESS;
            case "Pass", "DEMU", "MEMU" -> TrainCategory.PASSENGER;
            default -> TrainCategory.OTHER;
        };
    }

    // ---- timetables -----------------------------------------------------------------------

    /** A point on the train's path, before pass-through points are dropped. */
    private record Point(String code, LocalTime arrival, Integer arrivalDay, LocalTime departure, Integer departureDay,
            boolean halt) {

        Integer departureMinute() {
            return departure == null ? null : departureDay * 1440 + departure.getHour() * 60 + departure.getMinute();
        }

        Integer arrivalMinute() {
            return arrival == null ? null : arrivalDay * 1440 + arrival.getHour() * 60 + arrival.getMinute();
        }
    }

    private RoutePlan buildRoute(DatameetDataset.Train train, List<DatameetDataset.Stop> rawRows,
            Map<String, StationRow> stations) {
        String label = "Train " + train.number();
        if (rawRows.size() < 2) {
            return rejectRoute("timetable: fewer than two stops", label + ": has fewer than two timetable rows.");
        }
        List<DatameetDataset.Stop> sorted = new ArrayList<>(rawRows);
        sorted.sort(Comparator.comparing(DatameetDataset.Stop::id, Comparator.nullsLast(Comparator.naturalOrder())));
        // An intermediate row with neither time is a place the train passes untimed: drop it
        // (it often has no day either). Only a row that has times but no day is a real defect.
        List<DatameetDataset.Stop> rows = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            DatameetDataset.Stop row = sorted.get(i);
            boolean end = i == 0 || i == sorted.size() - 1;
            if (!end && time(row.arrival()) == null && time(row.departure()) == null) {
                count("untimedPointsDropped", 1);
            } else {
                rows.add(row);
            }
        }
        if (rows.size() < 2) {
            return rejectRoute("timetable: fewer than two stops", label + ": has fewer than two timed stops.");
        }

        if (rows.stream().anyMatch(r -> r.day() == null)) {
            return rejectRoute("timetable: a stop has no day", label + ": a stop has no day number.");
        }
        Set<String> seen = new HashSet<>();
        for (DatameetDataset.Stop row : rows) {
            String code = row.stationCode() == null ? "" : row.stationCode().strip().toUpperCase(Locale.ROOT);
            if (!stations.containsKey(code)) {
                return rejectRoute("timetable: uses an unknown or invalid station",
                        label + ": uses station " + code + ", which was not imported.");
            }
            if (!seen.add(code)) {
                return rejectRoute("timetable: visits a station more than once",
                        label + ": visits " + code + " more than once (circular routes are not supported).");
            }
        }

        int base = rows.getFirst().day();
        List<Point> points = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            DatameetDataset.Stop row = rows.get(i);
            String code = row.stationCode().strip().toUpperCase(Locale.ROOT);
            LocalTime arrival = time(row.arrival());
            LocalTime departure = time(row.departure());
            int day = row.day() - base;
            boolean first = i == 0;
            boolean last = i == rows.size() - 1;
            if (first) {
                if (departure == null) {
                    return rejectRoute("timetable: origin has no departure time", label + ": the first stop has no departure time.");
                }
                points.add(new Point(code, null, null, departure, day, true)); // an origin arrival time is meaningless
            } else if (last) {
                if (arrival == null) {
                    return rejectRoute("timetable: destination has no arrival time", label + ": the last stop has no arrival time.");
                }
                points.add(new Point(code, arrival, day, null, null, true));
            } else {
                if (arrival == null || departure == null) {
                    return rejectRoute("timetable: an intermediate stop is missing a time",
                            label + ": stop " + code + " is missing its arrival or departure time.");
                }
                // A halt that runs past midnight leaves on the next day.
                int departureDay = departure.isBefore(arrival) ? day + 1 : day;
                points.add(new Point(code, arrival, day, departure, departureDay, !arrival.equals(departure)));
            }
        }

        double[] cumulative = estimateDistances(points, stations, train.distance());
        if (cumulative == null) {
            return rejectRoute("timetable: no distance information",
                    label + ": has no total distance and no station coordinates to estimate one.");
        }

        List<StopDraft> stops = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            Point p = points.get(i);
            if (!p.halt()) {
                count("passingPointsDropped", 1);
                continue;
            }
            stops.add(new StopDraft(p.code(), p.arrival(), p.arrivalDay(), p.departure(), p.departureDay(),
                    (int) Math.round(cumulative[i]), true, true));
        }
        List<String> issues = RouteRules.check(stops);
        if (!issues.isEmpty()) {
            return rejectRoute("timetable: times or distances are inconsistent", label + ": " + issues.getFirst());
        }
        return new RoutePlan(train.number(), stops);
    }

    /**
     * Cumulative distance from the origin at every point, or null when nothing is known.
     * Each leg is weighted by straight-line distance when both ends have coordinates, otherwise
     * by travel time converted at the train's average speed over the measured legs.
     */
    private static double[] estimateDistances(List<Point> points, Map<String, StationRow> stations, Integer total) {
        int legs = points.size() - 1;
        double[] weight = new double[legs];
        boolean[] measured = new boolean[legs];
        double measuredKm = 0;
        double measuredMinutes = 0;
        double[] minutes = new double[legs];

        for (int i = 0; i < legs; i++) {
            Point from = points.get(i);
            Point to = points.get(i + 1);
            Integer leave = from.departureMinute();
            Integer reach = to.arrivalMinute();
            minutes[i] = leave == null || reach == null ? 0 : Math.max(0, reach - leave);
            StationRow a = stations.get(from.code());
            StationRow b = stations.get(to.code());
            if (a.latitude() != null && b.latitude() != null) {
                weight[i] = haversineKm(a, b);
                measured[i] = true;
                measuredKm += weight[i];
                measuredMinutes += minutes[i];
            }
        }
        Double kmPerMinute = measuredMinutes > 0 ? measuredKm / measuredMinutes : null;
        boolean anyMeasured = false;
        for (int i = 0; i < legs; i++) {
            if (measured[i]) {
                anyMeasured = true;
            } else {
                weight[i] = kmPerMinute == null ? minutes[i] : minutes[i] * kmPerMinute;
            }
        }
        double sum = 0;
        for (double w : weight) {
            sum += w;
        }
        boolean knownTotal = total != null && total > 0;
        if (sum <= 0 || (!knownTotal && !anyMeasured)) {
            return null;
        }
        double target = knownTotal ? total : sum;

        double[] cumulative = new double[points.size()];
        double running = 0;
        for (int i = 0; i < legs; i++) {
            running += weight[i];
            cumulative[i + 1] = target * running / sum;
        }
        return cumulative;
    }

    private static double haversineKm(StationRow a, StationRow b) {
        double lat1 = Math.toRadians(a.latitude().doubleValue());
        double lat2 = Math.toRadians(b.latitude().doubleValue());
        double dLat = lat2 - lat1;
        double dLng = Math.toRadians(b.longitude().doubleValue() - a.longitude().doubleValue());
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    private static LocalTime time(String text) {
        if (text == null || text.isBlank() || text.equalsIgnoreCase("None")) {
            return null;
        }
        try {
            return LocalTime.parse(text.strip());
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    // ---- bookkeeping ----------------------------------------------------------------------

    private RoutePlan rejectRoute(String reason, String problem) {
        reject(reason, problem);
        count("timetablesRejected", 1);
        return null;
    }

    private void reject(String reason, String problem) {
        reasons.merge(reason, 1, Integer::sum);
        if (problems.size() < MAX_LISTED_PROBLEMS) {
            problems.add(problem);
        }
    }

    private void count(String key, int amount) {
        counts.merge(key, amount, Integer::sum);
    }
}
