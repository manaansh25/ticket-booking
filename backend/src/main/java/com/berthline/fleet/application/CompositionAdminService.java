package com.berthline.fleet.application;

import com.berthline.fleet.domain.CoachLayout;
import com.berthline.fleet.domain.Composition;
import com.berthline.fleet.domain.CompositionCoach;
import com.berthline.fleet.domain.CompositionRules;
import com.berthline.fleet.domain.CompositionRules.CoachPlan;
import com.berthline.fleet.domain.FleetError;
import com.berthline.fleet.domain.FleetStatus;
import com.berthline.fleet.domain.Quota;
import com.berthline.fleet.domain.TravelClass;
import com.berthline.fleet.infrastructure.CoachLayoutRepository;
import com.berthline.fleet.infrastructure.CompositionRepository;
import com.berthline.fleet.infrastructure.CompositionSeatStore;
import com.berthline.fleet.infrastructure.CompositionSeatStore.CoachSeatCount;
import com.berthline.railway.RailwayLookup;
import com.berthline.railway.RailwayLookup.TrainInfo;
import com.berthline.shared.audit.AuditService;
import com.berthline.shared.error.ApiException;
import com.berthline.shared.error.CommonError;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A train's coaches over a date range. DRAFT (edit coaches and seat quotas) -> PUBLISHED (frozen:
 * bookings will point at its seats) -> RETIRED. To change a published composition, copy it.
 */
@Service
public class CompositionAdminService {

    /** A request to add one coach: its code (e.g. "B1") and the layout it is built from. */
    public record CoachRequest(String coachCode, long layoutId) {
    }

    /** Sets quota (and RAC) for seat numbers {@code fromSeat}..{@code toSeat} of one coach. */
    public record QuotaAssignment(String coachCode, int fromSeat, int toSeat, Quota quota, boolean racBerth) {
    }

    /** A composition's state for the audit trail. */
    record CompositionSnapshot(Long id, Long trainId, int versionNo, FleetStatus status, LocalDate effectiveFrom,
            LocalDate effectiveTo, int version, List<String> coaches) {

        static CompositionSnapshot of(Composition c) {
            return new CompositionSnapshot(c.getId(), c.getTrainId(), c.getVersionNo(), c.getStatus(), c.getEffectiveFrom(),
                    c.getEffectiveTo(), c.getVersion(), c.getCoaches().stream()
                            .map(k -> k.getCoachCode() + ":" + k.getLayout().getCode()).toList());
        }
    }

    private final CompositionRepository compositions;
    private final CoachLayoutRepository layouts;
    private final CompositionSeatStore seats;
    private final RailwayLookup railway;
    private final AuditService audit;
    private final Clock clock;

    CompositionAdminService(CompositionRepository compositions, CoachLayoutRepository layouts, CompositionSeatStore seats,
            RailwayLookup railway, AuditService audit, Clock clock) {
        this.compositions = compositions;
        this.layouts = layouts;
        this.seats = seats;
        this.railway = railway;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public CompositionView createDraft(long trainId, LocalDate effectiveFrom, LocalDate effectiveTo, Long copyFromId) {
        requireDateOrder(effectiveFrom, effectiveTo);
        // Locking the train makes "highest number + 1" safe when two admins create drafts at once.
        TrainInfo train = railway.lockTrain(trainId)
                .orElseThrow(() -> new ApiException(FleetError.TRAIN_NOT_FOUND, "No train with this id."));
        Composition draft = new Composition(trainId, compositions.maxVersionNo(trainId) + 1, effectiveFrom, effectiveTo,
                clock.instant());
        compositions.save(draft);
        if (copyFromId != null) {
            Composition source = load(copyFromId);
            if (!source.getTrainId().equals(trainId)) {
                throw new ApiException(CommonError.BAD_REQUEST, "You can only copy a composition of the same train.");
            }
            source.getCoaches().forEach(k -> draft.addCoach(k.getCoachCode(), k.getLayout()));
            compositions.flush();
            seats.createSeats(draft.getId());
            seats.copySettings(source.getId(), draft.getId());
        }
        compositions.flush();
        audit.record("COMPOSITION_CREATED", "COMPOSITION", draft.getId(), null, CompositionSnapshot.of(draft));
        return view(draft, train);
    }

    /** Replaces the coach list (and dates). Seats are rebuilt from the layouts with General quota. */
    @Transactional
    public CompositionView replaceCoaches(long id, int expectedVersion, LocalDate effectiveFrom, LocalDate effectiveTo,
            List<CoachRequest> coaches) {
        requireDateOrder(effectiveFrom, effectiveTo);
        Composition composition = loadForChange(id, expectedVersion, FleetStatus.DRAFT);
        List<CoachRequest> normalised = coaches.stream()
                .map(c -> new CoachRequest(c.coachCode().strip().toUpperCase(Locale.ROOT), c.layoutId())).toList();
        Map<Long, CoachLayout> byId = layouts.findByIdIn(normalised.stream().map(CoachRequest::layoutId).toList())
                .stream().collect(Collectors.toMap(CoachLayout::getId, Function.identity()));

        List<String> issues = new ArrayList<>();
        List<CoachPlan> plans = new ArrayList<>();
        for (CoachRequest coach : normalised) {
            CoachLayout layout = byId.get(coach.layoutId());
            if (layout == null) {
                issues.add("Coach " + coach.coachCode() + ": layout " + coach.layoutId() + " does not exist.");
            } else {
                plans.add(new CoachPlan(coach.coachCode(), layout.getCode(), layout.getTravelClass(), layout.getStatus()));
            }
        }
        issues.addAll(CompositionRules.check(plans));
        if (!issues.isEmpty()) {
            throw new ApiException(FleetError.COMPOSITION_INVALID, "These coaches cannot be used.", Map.of("issues", issues));
        }

        CompositionSnapshot before = CompositionSnapshot.of(composition);
        composition.changeDates(effectiveFrom, effectiveTo, clock.instant());
        composition.clearCoaches(clock.instant());
        compositions.flush(); // removes old coaches (their seats go with them) before new ones are inserted
        normalised.forEach(c -> composition.addCoach(c.coachCode(), byId.get(c.layoutId())));
        compositions.flush();
        seats.createSeats(id);
        audit.record("COMPOSITION_UPDATED", "COMPOSITION", id, before, CompositionSnapshot.of(composition));
        return view(composition, train(composition));
    }

    /** Applies quota assignments in order, all or nothing. Later ranges override earlier ones. */
    @Transactional
    public CompositionView assignQuotas(long id, int expectedVersion, List<QuotaAssignment> assignments) {
        Composition composition = loadForChange(id, expectedVersion, FleetStatus.DRAFT);
        Map<String, CompositionCoach> coaches = composition.getCoaches().stream()
                .collect(Collectors.toMap(CompositionCoach::getCoachCode, Function.identity()));
        List<String> issues = new ArrayList<>();
        for (QuotaAssignment a : assignments) {
            String where = "Coach " + a.coachCode() + " seats " + a.fromSeat() + "-" + a.toSeat();
            if (!coaches.containsKey(a.coachCode())) {
                issues.add(where + ": there is no such coach in this composition.");
            } else if (a.fromSeat() > a.toSeat()) {
                issues.add(where + ": the first seat is after the last.");
            } else if (a.racBerth() && a.quota() != Quota.GENERAL) {
                issues.add(where + ": RAC berths belong to the general quota.");
            } else if (a.racBerth() && seats.countNotRacCapable(id, a.coachCode(), a.fromSeat(), a.toSeat()) > 0) {
                issues.add(where + ": only side lower berths can be RAC berths; narrow the range.");
            }
        }
        if (!issues.isEmpty()) {
            throw new ApiException(FleetError.COMPOSITION_INVALID, "These assignments cannot be applied.",
                    Map.of("issues", issues));
        }
        int changed = 0;
        for (QuotaAssignment a : assignments) {
            changed += seats.assign(id, a.coachCode(), a.fromSeat(), a.toSeat(), a.quota(), a.racBerth());
        }
        composition.touch(clock.instant()); // seat rows changed outside JPA: move the version on
        compositions.flush();
        audit.record("COMPOSITION_QUOTAS_CHANGED", "COMPOSITION", id, null,
                Map.of("assignments", assignments, "seatsChanged", changed));
        return view(composition, train(composition));
    }

    @Transactional
    public CompositionView publish(long id, int expectedVersion) {
        Composition composition = loadForChange(id, expectedVersion, FleetStatus.DRAFT);
        TrainInfo train = train(composition);
        List<String> issues = publishIssues(composition, train);
        if (!issues.isEmpty()) {
            throw new ApiException(FleetError.COMPOSITION_INVALID, "Fix these problems before publishing.",
                    Map.of("issues", issues));
        }
        CompositionSnapshot before = CompositionSnapshot.of(composition);
        composition.publish(clock.instant());
        try {
            compositions.flush(); // the database refuses overlapping published compositions of one train
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(FleetError.COMPOSITION_OVERLAPS_PUBLISHED,
                    "Another published composition of this train covers some of these dates. Retire it or change the dates first.");
        }
        audit.record("COMPOSITION_PUBLISHED", "COMPOSITION", id, before, CompositionSnapshot.of(composition));
        return view(composition, train);
    }

    @Transactional
    public CompositionView retire(long id, int expectedVersion) {
        Composition composition = loadForChange(id, expectedVersion, FleetStatus.PUBLISHED);
        CompositionSnapshot before = CompositionSnapshot.of(composition);
        composition.retire(clock.instant());
        compositions.flush();
        audit.record("COMPOSITION_RETIRED", "COMPOSITION", id, before, CompositionSnapshot.of(composition));
        return view(composition, train(composition));
    }

    @Transactional
    public void deleteDraft(long id) {
        Composition composition = load(id);
        if (composition.getStatus() != FleetStatus.DRAFT) {
            throw new ApiException(FleetError.COMPOSITION_NOT_EDITABLE,
                    "Only drafts can be deleted. Retire a published composition instead.");
        }
        CompositionSnapshot before = CompositionSnapshot.of(composition);
        compositions.delete(composition);
        compositions.flush();
        audit.record("COMPOSITION_DELETED", "COMPOSITION", id, before, null);
    }

    @Transactional(readOnly = true)
    public CompositionView get(long id) {
        Composition composition = load(id);
        return view(composition, train(composition));
    }

    @Transactional(readOnly = true)
    public List<CompositionView.Summary> listForTrain(long trainId) {
        railway.train(trainId).orElseThrow(() -> new ApiException(FleetError.TRAIN_NOT_FOUND, "No train with this id."));
        return compositions.findByTrainIdOrderByVersionNoDesc(trainId).stream()
                .map(c -> new CompositionView.Summary(c.getId(), c.getVersionNo(), c.getStatus(), c.getEffectiveFrom(),
                        c.getEffectiveTo(), c.getCoaches().size(), c.getVersion()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<CompositionSeatStore.Seat> coachSeats(long id, String coachCode) {
        Composition composition = load(id);
        String code = coachCode.strip().toUpperCase(Locale.ROOT);
        if (composition.getCoaches().stream().noneMatch(k -> k.getCoachCode().equals(code))) {
            throw new ApiException(FleetError.COACH_NOT_FOUND, "This composition has no coach " + code + ".");
        }
        return seats.seats(id, code);
    }

    private CompositionView view(Composition c, TrainInfo train) {
        Map<String, List<CoachSeatCount>> counts = seats.counts(c.getId()).stream()
                .collect(Collectors.groupingBy(CoachSeatCount::coachCode));
        List<CompositionView.Coach> coaches = c.getCoaches().stream().map(k -> {
            List<CoachSeatCount> rows = counts.getOrDefault(k.getCoachCode(), List.of());
            int general = sum(rows, Quota.GENERAL);
            int tatkal = sum(rows, Quota.TATKAL);
            int rac = rows.stream().mapToInt(CoachSeatCount::racBerths).sum();
            return new CompositionView.Coach(k.getPosition(), k.getCoachCode(), k.getTravelClass(), k.getLayout().getId(),
                    k.getLayout().getCode(), general + tatkal, general, tatkal, rac);
        }).toList();

        Map<TravelClass, int[]> totals = new EnumMap<>(TravelClass.class);
        for (CompositionView.Coach k : coaches) {
            int[] t = totals.computeIfAbsent(k.travelClass(), x -> new int[4]);
            t[0]++;
            t[1] += k.generalSeats();
            t[2] += k.tatkalSeats();
            t[3] += k.racBerths();
        }
        List<CompositionView.ClassTotal> classTotals = totals.entrySet().stream()
                .map(e -> new CompositionView.ClassTotal(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2],
                        e.getValue()[3]))
                .toList();
        List<String> issues = c.getStatus() == FleetStatus.DRAFT ? publishIssues(c, train) : List.of();
        return new CompositionView(c.getId(), c.getTrainId(), train.number(), c.getVersionNo(), c.getStatus(),
                c.getEffectiveFrom(), c.getEffectiveTo(), c.getVersion(), coaches, classTotals, issues);
    }

    private static int sum(List<CoachSeatCount> rows, Quota quota) {
        return rows.stream().filter(r -> r.quota() == quota).mapToInt(CoachSeatCount::seats).sum();
    }

    private static List<String> publishIssues(Composition c, TrainInfo train) {
        List<String> issues = new ArrayList<>(CompositionRules.check(c.getCoaches().stream()
                .map(k -> new CoachPlan(k.getCoachCode(), k.getLayout().getCode(), k.getTravelClass(), k.getLayout().getStatus()))
                .toList()));
        if (!train.active()) {
            issues.add("The train is inactive.");
        }
        return issues;
    }

    private TrainInfo train(Composition c) {
        return railway.train(c.getTrainId()).orElseThrow();
    }

    private Composition loadForChange(long id, int expectedVersion, FleetStatus required) {
        Composition composition = load(id);
        if (composition.getVersion() != expectedVersion) {
            throw new ApiException(CommonError.CONFLICT, "This record was changed by someone else. Reload it and try again.");
        }
        if (composition.getStatus() != required) {
            throw new ApiException(FleetError.COMPOSITION_NOT_EDITABLE, "This composition is "
                    + composition.getStatus().name().toLowerCase() + "; the action needs it to be "
                    + required.name().toLowerCase() + ".");
        }
        return composition;
    }

    private Composition load(long id) {
        return compositions.findWithCoaches(id)
                .orElseThrow(() -> new ApiException(FleetError.COMPOSITION_NOT_FOUND, "No composition with this id."));
    }

    private static void requireDateOrder(LocalDate from, LocalDate to) {
        if (to != null && to.isBefore(from)) {
            throw new ApiException(CommonError.VALIDATION_FAILED, "The end date is before the start date.");
        }
    }
}
