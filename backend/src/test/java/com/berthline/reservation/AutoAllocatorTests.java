package com.berthline.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import com.berthline.inventory.InventoryApi.SeatRef;
import com.berthline.reservation.domain.AutoAllocator;
import com.berthline.reservation.domain.AutoAllocator.Traveller;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;
import org.junit.jupiter.api.Test;

class AutoAllocatorTests {

    private static final String[] BAY = {"LB", "MB", "UB", "LB", "MB", "UB", "SL", "SU"};

    /** Free seats of a 72-berth sleeper coach (9 bays of 8) for which {@code free} is true. */
    private static List<SeatRef> coach(String code, int position, IntPredicate free) {
        List<SeatRef> seats = new ArrayList<>();
        for (int n = 1; n <= 72; n++) {
            if (free.test(n)) {
                seats.add(new SeatRef(n, code, position, n, BAY[(n - 1) % 8], (n - 1) / 8 + 1, null, "SL", "GENERAL", false));
            }
        }
        return seats;
    }

    private static List<Traveller> adults(int count) {
        return java.util.Collections.nCopies(count, new Traveller(35, null));
    }

    private static Set<Integer> bays(List<SeatRef> seats) {
        return new java.util.HashSet<>(seats.stream().map(SeatRef::bayNo).toList());
    }

    @Test
    void aFamilyOfFourSitsInOneBay() {
        List<SeatRef> chosen = AutoAllocator.choose(coach("S1", 0, n -> true), adults(4)).orElseThrow();

        assertThat(bays(chosen)).hasSize(1);
        assertThat(chosen).extracting(SeatRef::coachCode).containsOnly("S1");
    }

    @Test
    void theTightestFittingBayIsUsedSoWholeBaysStayFree() {
        // Bay 1 has all 8 free; bay 2 has exactly 2 free (seats 9 and 10).
        List<SeatRef> free = coach("S1", 0, n -> n <= 10);

        List<SeatRef> chosen = AutoAllocator.choose(free, adults(2)).orElseThrow();

        assertThat(chosen).extracting(SeatRef::seatNo).containsExactlyInAnyOrder(9, 10);
    }

    @Test
    void preferencesAreHonouredAndSeniorsGetLowerBerths() {
        List<Traveller> group = List.of(new Traveller(30, "UB"), new Traveller(68, null), new Traveller(30, "SL"));

        List<SeatRef> chosen = AutoAllocator.choose(coach("S1", 0, n -> true), group).orElseThrow();

        assertThat(chosen.get(0).berthType()).isEqualTo("UB");
        assertThat(chosen.get(1).berthType()).isIn("LB", "SL");
        assertThat(chosen.get(2).berthType()).isEqualTo("SL");
        assertThat(bays(chosen)).hasSize(1);
    }

    @Test
    void aPreferenceThatOnlyAnotherCoachCanMeetWinsOverATighterBay() {
        // S1's side lowers are taken (for example RAC berths); S2 has a whole free bay.
        List<SeatRef> free = new ArrayList<>(coach("S1", 0, n -> n <= 8 && n != 7));
        free.addAll(coach("S2", 1, n -> n <= 8));
        List<Traveller> couple = List.of(new Traveller(64, null), new Traveller(66, "SL"));

        List<SeatRef> chosen = AutoAllocator.choose(free, couple).orElseThrow();

        assertThat(chosen).extracting(SeatRef::coachCode).containsOnly("S2");
        assertThat(chosen.get(1).berthType()).isEqualTo("SL");
        assertThat(chosen.get(0).berthType()).isEqualTo("LB");
    }

    @Test
    void oneCoachIsPreferredOverAFasterSplit() {
        // S1 has 3 free (in different bays); S2 has 4 free in one bay. A group of 4 goes to S2.
        List<SeatRef> free = new ArrayList<>(coach("S1", 0, n -> n == 1 || n == 20 || n == 40));
        free.addAll(coach("S2", 1, n -> n >= 9 && n <= 12));

        List<SeatRef> chosen = AutoAllocator.choose(free, adults(4)).orElseThrow();

        assertThat(chosen).extracting(SeatRef::coachCode).containsOnly("S2");
    }

    @Test
    void whenNoCoachFitsTheGroupIsSpreadOverTheFewestCoaches() {
        List<SeatRef> free = new ArrayList<>(coach("S1", 0, n -> n <= 2));
        free.addAll(coach("S2", 1, n -> n <= 3));
        free.addAll(coach("S3", 2, n -> n == 1));

        List<SeatRef> chosen = AutoAllocator.choose(free, adults(5)).orElseThrow();

        assertThat(chosen).hasSize(5).doesNotHaveDuplicates();
        assertThat(chosen).extracting(SeatRef::coachCode).containsOnly("S1", "S2");
    }

    @Test
    void notEnoughSeatsGivesNothing() {
        assertThat(AutoAllocator.choose(coach("S1", 0, n -> n <= 2), adults(3))).isEmpty();
    }

    @Test
    void theSameInputAlwaysGivesTheSameSeats() {
        List<SeatRef> free = coach("S1", 0, n -> n % 3 != 0);
        assertThat(AutoAllocator.choose(free, adults(3))).isEqualTo(AutoAllocator.choose(free, adults(3)));
    }
}
