package com.berthline.fleet;

import static org.assertj.core.api.Assertions.assertThat;

import com.berthline.fleet.domain.BerthType;
import com.berthline.fleet.domain.LayoutRules;
import com.berthline.fleet.domain.LayoutSeatDraft;
import com.berthline.fleet.domain.LayoutTemplate;
import com.berthline.fleet.domain.TravelClass;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class LayoutTemplateTests {

    @ParameterizedTest
    @EnumSource(LayoutTemplate.class)
    void everyTemplatePassesTheLayoutRules(LayoutTemplate template) {
        assertThat(LayoutRules.check(template.travelClass(), template.gridRows(), template.gridCols(), template.seats()))
                .isEmpty();
    }

    @Test
    void seatCountsMatchTheDescriptions() {
        assertThat(LayoutTemplate.SL_72.seats()).hasSize(72);
        assertThat(LayoutTemplate.AC3_72.seats()).hasSize(72);
        assertThat(LayoutTemplate.AC2_48.seats()).hasSize(48);
        assertThat(LayoutTemplate.AC1_24.seats()).hasSize(24);
        assertThat(LayoutTemplate.CC_75.seats()).hasSize(75);
        assertThat(LayoutTemplate.EC_56.seats()).hasSize(56);
    }

    @Test
    void aSleeperBayIsNumberedLowerMiddleUpperThenSideBerths() {
        List<BerthType> firstBay = LayoutTemplate.SL_72.seats().subList(0, 8).stream().map(LayoutSeatDraft::berthType).toList();

        assertThat(firstBay).containsExactly(BerthType.LB, BerthType.MB, BerthType.UB, BerthType.LB, BerthType.MB,
                BerthType.UB, BerthType.SL, BerthType.SU);
        assertThat(LayoutTemplate.SL_72.seats().get(71).seatNo()).isEqualTo(72);
        assertThat(LayoutTemplate.SL_72.seats().get(71).bayNo()).isEqualTo(9);
    }

    @Test
    void onlySideLowerBerthsCanBeRacBerths() {
        List<LayoutSeatDraft> seats = LayoutTemplate.AC3_72.seats();
        assertThat(seats).filteredOn(LayoutSeatDraft::racCapable).hasSize(9)
                .allMatch(s -> s.berthType() == BerthType.SL);
        assertThat(LayoutTemplate.AC1_24.seats()).noneMatch(LayoutSeatDraft::racCapable);
    }

    @Test
    void firstClassSeatsBelongToLetteredCabins() {
        assertThat(LayoutTemplate.AC1_24.seats().stream().map(LayoutSeatDraft::cabinCode).distinct())
                .containsExactly("A", "B", "C", "D", "E", "F");
    }

    @Test
    void chairCarRowsHaveWindowAndAisleOnBothSides() {
        List<BerthType> firstRow = LayoutTemplate.CC_75.seats().subList(0, 5).stream().map(LayoutSeatDraft::berthType).toList();

        assertThat(firstRow).containsExactly(BerthType.WS, BerthType.MS, BerthType.AS, BerthType.AS, BerthType.WS);
    }

    @Test
    void rulesCatchBadCustomSeats() {
        List<LayoutSeatDraft> seats = List.of(
                new LayoutSeatDraft(1, BerthType.WS, 1, null, 0, 0, false),      // a chair in a sleeper coach
                new LayoutSeatDraft(1, BerthType.LB, 1, null, 9, 0, false),      // duplicate number, off the grid
                new LayoutSeatDraft(2, BerthType.LB, 1, null, 0, 0, true));      // same cell; RAC on a lower berth

        assertThat(LayoutRules.check(TravelClass.SLEEPER, 5, 18, seats)).containsExactlyInAnyOrder(
                "Seat 1: window is not a berth type of Sleeper.",
                "Seat 1: the number is used twice.",
                "Seat 1: its position is outside the 5 x 18 grid.",
                "Seat 2: shares its grid position with another seat.",
                "Seat 2: only side lower berths can be RAC berths.");
    }
}
