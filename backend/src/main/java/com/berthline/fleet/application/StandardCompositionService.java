package com.berthline.fleet.application;

import com.berthline.fleet.domain.CoachLayout;
import com.berthline.fleet.domain.Composition;
import com.berthline.fleet.domain.LayoutTemplate;
import com.berthline.fleet.domain.Quota;
import com.berthline.fleet.domain.TravelClass;
import com.berthline.fleet.infrastructure.CoachLayoutRepository;
import com.berthline.fleet.infrastructure.CompositionRepository;
import com.berthline.fleet.infrastructure.CompositionSeatStore;
import com.berthline.railway.RailwayLookup;
import com.berthline.railway.RailwayLookup.TrainInfo;
import com.berthline.shared.audit.AuditService;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Gives every reserved train that has no composition a published, simulated standard composition,
 * so imported timetables can be booked. The rakes are typical shapes per train category, not real
 * consists, and administrators can replace any of them (copy, edit, publish a new version).
 *
 * <p>Defaults: in a class with two or more coaches, the first third of the last coach's seats is
 * Tatkal quota; in sleeper, 3A and 2A, the side lower berths of the first coach are RAC berths.
 * Passenger trains are skipped: they carry no reserved coaches.
 */
@Service
public class StandardCompositionService {

    public record Result(int created, int skippedPassengerTrains, int skippedAlreadyComposed) {
    }

    private record CoachGroup(TravelClass travelClass, int count) {
    }

    private static final Map<String, List<CoachGroup>> RAKES = Map.of(
            "RAJDHANI", List.of(new CoachGroup(TravelClass.AC1, 1), new CoachGroup(TravelClass.AC2, 3), new CoachGroup(TravelClass.AC3, 8)),
            "DURONTO", List.of(new CoachGroup(TravelClass.AC2, 2), new CoachGroup(TravelClass.AC3, 6), new CoachGroup(TravelClass.SLEEPER, 4)),
            "SHATABDI", List.of(new CoachGroup(TravelClass.EC, 1), new CoachGroup(TravelClass.CC, 8)));
    private static final List<CoachGroup> MAIL_EXPRESS_RAKE = List.of(new CoachGroup(TravelClass.AC2, 1),
            new CoachGroup(TravelClass.AC3, 4), new CoachGroup(TravelClass.SLEEPER, 8));
    private static final Map<TravelClass, LayoutTemplate> LAYOUT_FOR = Map.of(
            TravelClass.SLEEPER, LayoutTemplate.SL_72, TravelClass.AC3, LayoutTemplate.AC3_72,
            TravelClass.AC2, LayoutTemplate.AC2_48, TravelClass.AC1, LayoutTemplate.AC1_24,
            TravelClass.CC, LayoutTemplate.CC_75, TravelClass.EC, LayoutTemplate.EC_56);
    private static final Set<TravelClass> RAC_CLASSES = Set.of(TravelClass.SLEEPER, TravelClass.AC3, TravelClass.AC2);
    private static final int BATCH = 100;

    private static final Logger log = LoggerFactory.getLogger(StandardCompositionService.class);

    private final CompositionRepository compositions;
    private final CoachLayoutRepository layouts;
    private final CompositionSeatStore seats;
    private final RailwayLookup railway;
    private final AuditService audit;
    private final TransactionTemplate transactions;
    private final EntityManager entityManager;
    private final Clock clock;

    StandardCompositionService(CompositionRepository compositions, CoachLayoutRepository layouts, CompositionSeatStore seats,
            RailwayLookup railway, AuditService audit, TransactionTemplate transactions, EntityManager entityManager,
            Clock clock) {
        this.compositions = compositions;
        this.layouts = layouts;
        this.seats = seats;
        this.railway = railway;
        this.audit = audit;
        this.transactions = transactions;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    /** Batches of {@value #BATCH} trains, each in its own transaction, so a large network does not hold one huge one. */
    public Result createMissing(LocalDate effectiveFrom) {
        Map<TravelClass, Long> layoutIds = transactions.execute(tx -> standardLayouts());
        Set<Long> composed = new HashSet<>(compositions.trainIdsWithCompositions());
        List<TrainInfo> todo = new ArrayList<>();
        int passenger = 0;
        int existing = 0;
        for (TrainInfo train : railway.activeTrains()) {
            if ("PASSENGER".equals(train.category())) {
                passenger++;
            } else if (composed.contains(train.id())) {
                existing++;
            } else {
                todo.add(train);
            }
        }
        for (int from = 0; from < todo.size(); from += BATCH) {
            List<TrainInfo> batch = todo.subList(from, Math.min(todo.size(), from + BATCH));
            transactions.executeWithoutResult(tx -> {
                batch.forEach(train -> compose(train, effectiveFrom, layoutIds));
                entityManager.flush();
                entityManager.clear(); // keep the persistence context small across thousands of trains
            });
        }
        Result result = new Result(todo.size(), passenger, existing);
        transactions.executeWithoutResult(tx -> {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("effectiveFrom", effectiveFrom.toString());
            details.put("result", result);
            audit.record("STANDARD_COMPOSITIONS_CREATED", "COMPOSITION_BATCH", effectiveFrom, null, details);
        });
        log.info("Standard compositions from {}: {}", effectiveFrom, result);
        return result;
    }

    private void compose(TrainInfo train, LocalDate effectiveFrom, Map<TravelClass, Long> layoutIds) {
        List<CoachGroup> rake = RAKES.getOrDefault(train.category(), MAIL_EXPRESS_RAKE);
        Composition composition = new Composition(train.id(), 1, effectiveFrom, null, clock.instant());
        for (CoachGroup group : rake) {
            CoachLayout layout = entityManager.getReference(CoachLayout.class, layoutIds.get(group.travelClass()));
            for (int n = 1; n <= group.count(); n++) {
                composition.addCoach(group.travelClass().coachPrefix() + n, layout);
            }
        }
        compositions.save(composition);
        entityManager.flush();
        seats.createSeats(composition.getId());
        for (CoachGroup group : rake) {
            String prefix = group.travelClass().coachPrefix();
            if (RAC_CLASSES.contains(group.travelClass())) {
                seats.markRacBerths(composition.getId(), prefix + 1);
            }
            if (group.count() >= 2) {
                int tatkal = LAYOUT_FOR.get(group.travelClass()).seats().size() / 3;
                seats.assign(composition.getId(), prefix + group.count(), 1, tatkal, Quota.TATKAL, false);
            }
        }
        composition.publish(clock.instant());
    }

    /** The active layout for each class, created from its template the first time ("STD-SL-72" and so on). */
    private Map<TravelClass, Long> standardLayouts() {
        Map<TravelClass, Long> ids = new LinkedHashMap<>();
        LAYOUT_FOR.forEach((travelClass, template) -> {
            String code = "STD-" + travelClass.code() + "-" + template.seats().size();
            CoachLayout layout = layouts.findByCode(code).orElseGet(() -> {
                CoachLayout created = new CoachLayout(code, travelClass, "Standard " + template.description(),
                        template.gridRows(), template.gridCols(), clock.instant());
                created.addSeats(template.seats());
                created.activate(clock.instant());
                return layouts.saveAndFlush(created);
            });
            ids.put(travelClass, layout.getId());
        });
        return ids;
    }
}
