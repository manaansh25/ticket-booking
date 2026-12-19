package com.berthline.reservation.domain;

import com.berthline.inventory.InventoryApi.SeatRef;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Chooses seats for a group from the free seats of one class, in this order of importance:
 * <ol>
 *   <li>everyone in one coach, in as few bays (or cabins, or seat rows) as possible;</li>
 *   <li>berth preferences, then lower berths for senior citizens (60+);</li>
 *   <li>the tightest bay that fits, so whole bays stay free for bigger groups;</li>
 *   <li>the coach nearest the front.</li>
 * </ol>
 * Only if no single coach has room is the group spread over several coaches, fullest-free first.
 * Pure and deterministic: the same input always gives the same seats.
 */
public final class AutoAllocator {

    /** A passenger as the allocator sees them; {@code preference} is a berth type or null. */
    public record Traveller(int age, String preference) {
    }

    private static final Set<String> LOWER = Set.of("LB", "SL");
    private static final int SENIOR_AGE = 60;

    private AutoAllocator() {
    }

    /** One seat per traveller, in traveller order; empty when there are not enough seats. */
    public static Optional<List<SeatRef>> choose(List<SeatRef> free, List<Traveller> travellers) {
        int n = travellers.size();
        if (free.size() < n) {
            return Optional.empty();
        }
        Map<String, List<SeatRef>> byCoach = new LinkedHashMap<>();
        free.stream().sorted(Comparator.comparingInt(SeatRef::coachPosition).thenComparingInt(SeatRef::seatNo))
                .forEach(s -> byCoach.computeIfAbsent(s.coachCode(), k -> new ArrayList<>()).add(s));

        Candidate best = null;
        for (List<SeatRef> coachSeats : byCoach.values()) {
            if (coachSeats.size() < n) {
                continue;
            }
            List<List<SeatRef>> bays = baysToUse(coachSeats, n);
            List<SeatRef> pool = bays.stream().flatMap(List::stream).toList();
            List<SeatRef> assigned = assign(pool, travellers);
            Candidate candidate = new Candidate(assigned, bays.size(), pool.size(), matches(assigned, travellers),
                    coachSeats.getFirst().coachPosition());
            if (best == null || candidate.isBetterThan(best)) {
                best = candidate;
            }
        }
        if (best != null) {
            return Optional.of(best.seats());
        }
        return Optional.of(spread(byCoach, travellers));
    }

    private record Candidate(List<SeatRef> seats, int baysUsed, int poolSize, int preferenceMatches, int coachPosition) {

        boolean isBetterThan(Candidate other) {
            if (baysUsed != other.baysUsed) {
                return baysUsed < other.baysUsed;
            }
            if (preferenceMatches != other.preferenceMatches) {
                return preferenceMatches > other.preferenceMatches;
            }
            if (poolSize != other.poolSize) {
                return poolSize < other.poolSize;          // tighter fit leaves bigger gaps for bigger groups
            }
            return coachPosition < other.coachPosition;
        }
    }

    /** The fewest bays of one coach that hold n people: the smallest single bay that fits, else largest first. */
    private static List<List<SeatRef>> baysToUse(List<SeatRef> coachSeats, int n) {
        Map<String, List<SeatRef>> bays = new LinkedHashMap<>();
        coachSeats.forEach(s -> bays.computeIfAbsent(bayKey(s), k -> new ArrayList<>()).add(s));
        List<List<SeatRef>> ordered = new ArrayList<>(bays.values());

        Optional<List<SeatRef>> singleBay = ordered.stream().filter(b -> b.size() >= n)
                .min(Comparator.comparingInt(List::size));
        if (singleBay.isPresent()) {
            return List.of(singleBay.get());
        }
        ordered.sort(Comparator.comparingInt((List<SeatRef> b) -> b.size()).reversed());
        List<List<SeatRef>> chosen = new ArrayList<>();
        int seats = 0;
        for (List<SeatRef> bay : ordered) {
            chosen.add(bay);
            seats += bay.size();
            if (seats >= n) {
                break;
            }
        }
        return chosen;
    }

    private static List<SeatRef> spread(Map<String, List<SeatRef>> byCoach, List<Traveller> travellers) {
        List<List<SeatRef>> coaches = new ArrayList<>(byCoach.values());
        coaches.sort(Comparator.comparingInt((List<SeatRef> c) -> c.size()).reversed());
        List<SeatRef> pool = new ArrayList<>();
        for (List<SeatRef> coach : coaches) {
            int still = travellers.size() - pool.size();
            if (still <= 0) {
                break;
            }
            baysToUse(coach, Math.min(still, coach.size())).forEach(bay -> pool.addAll(bay));
        }
        return assign(pool, travellers);
    }

    /** Gives each traveller a seat from the pool: preferences first, then seniors on lower berths, then in order. */
    private static List<SeatRef> assign(List<SeatRef> pool, List<Traveller> travellers) {
        List<SeatRef> left = new ArrayList<>(pool);
        left.sort(Comparator.comparingInt(SeatRef::coachPosition).thenComparingInt(SeatRef::seatNo));
        SeatRef[] result = new SeatRef[travellers.size()];

        for (int i = 0; i < travellers.size(); i++) {
            String preference = travellers.get(i).preference();
            if (preference != null) {
                result[i] = take(left, s -> s.berthType().equals(preference));
            }
        }
        for (int i = 0; i < travellers.size(); i++) {
            if (result[i] == null && travellers.get(i).age() >= SENIOR_AGE) {
                result[i] = take(left, s -> LOWER.contains(s.berthType()));
            }
        }
        for (int i = 0; i < travellers.size(); i++) {
            if (result[i] == null) {
                result[i] = take(left, s -> true);
            }
        }
        return List.of(result);
    }

    private static SeatRef take(List<SeatRef> left, java.util.function.Predicate<SeatRef> wanted) {
        for (int i = 0; i < left.size(); i++) {
            if (wanted.test(left.get(i))) {
                return left.remove(i);
            }
        }
        return null;
    }

    private static int matches(List<SeatRef> seats, List<Traveller> travellers) {
        int matched = 0;
        for (int i = 0; i < travellers.size(); i++) {
            Traveller t = travellers.get(i);
            if (t.preference() != null ? seats.get(i).berthType().equals(t.preference())
                    : t.age() >= SENIOR_AGE && LOWER.contains(seats.get(i).berthType())) {
                matched++;
            }
        }
        return matched;
    }

    /** Bay, cabin or seat row; layouts without one fall back to groups of eight seat numbers. */
    private static String bayKey(SeatRef s) {
        if (s.bayNo() != null) {
            return "bay-" + s.bayNo();
        }
        return s.cabinCode() != null ? "cabin-" + s.cabinCode() : "block-" + (s.seatNo() - 1) / 8;
    }
}
