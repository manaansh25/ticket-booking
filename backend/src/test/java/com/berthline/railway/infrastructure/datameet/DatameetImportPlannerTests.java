package com.berthline.railway.infrastructure.datameet;

import static org.assertj.core.api.Assertions.assertThat;

import com.berthline.railway.application.DatameetImportPlanner;
import com.berthline.railway.application.DatameetImportPlanner.ImportPlan;
import com.berthline.railway.application.DatameetImportPlanner.RoutePlan;
import com.berthline.railway.domain.StopDraft;
import com.berthline.railway.domain.TrainCategory;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The planner on real rows from the dataset (see src/test/resources/datameet-fixture/README.md). */
class DatameetImportPlannerTests {

    private static ImportPlan plan;

    @BeforeAll
    static void readFixture() {
        DatameetReader reader = new DatameetReader(JsonMapper.builder().build());
        plan = DatameetImportPlanner.plan(reader.read(Path.of("src/test/resources/datameet-fixture")));
    }

    @Test
    void placeholderStationCodesAreRejected() {
        assertThat(plan.counts().get("stationsAccepted")).isEqualTo(plan.counts().get("stationsRead") - 2);
        assertThat(plan.reasons().get("station: code is not 2 to 8 letters or digits")).isEqualTo(2);
        assertThat(plan.stations()).noneMatch(s -> s.code().startsWith("XX"));
    }

    @Test
    void onlyTrainsWithAUsableTimetableAreImported() {
        assertThat(plan.trains()).extracting(t -> t.number()).containsExactlyInAnyOrder("12951", "52566");
        assertThat(plan.trains()).filteredOn(t -> t.number().equals("12951"))
                .singleElement().extracting(t -> t.category()).isEqualTo(TrainCategory.RAJDHANI);
        assertThat(plan.reasons()).containsEntry("train: number is not 4 or 5 digits", 1)        // 14096-Slip
                .containsEntry("timetable: a stop has no day", 1)                                // 11061
                .containsEntry("timetable: visits a station more than once", 1);                 // 52547
        assertThat(plan.problems()).anyMatch(p -> p.startsWith("Train 52547: visits"));
    }

    @Test
    void passThroughPointsAreDroppedLeavingTheRealHalts() {
        RoutePlan rajdhani = plan.routes().stream().filter(r -> r.trainNumber().equals("12951")).findFirst().orElseThrow();

        assertThat(rajdhani.stops()).extracting(StopDraft::stationCode)
                .containsExactly("BCT", "ST", "BRC", "RTM", "KOTA", "NDLS");
        assertThat(plan.counts().get("passingPointsDropped")).isGreaterThanOrEqualTo(196);
    }

    @Test
    void untimedPassingPointsWithoutADayAreDroppedNotFatal() {
        assertThat(plan.counts().get("untimedPointsDropped")).isPositive();
        assertThat(plan.routes()).anyMatch(r -> r.trainNumber().equals("52566"));
    }

    @Test
    void overnightTimesGetTheRightDays() {
        RoutePlan rajdhani = plan.routes().stream().filter(r -> r.trainNumber().equals("12951")).findFirst().orElseThrow();
        StopDraft origin = rajdhani.stops().getFirst();
        StopDraft delhi = rajdhani.stops().getLast();

        assertThat(origin.departureTime()).isEqualTo(LocalTime.of(16, 40));
        assertThat(origin.departureDay()).isZero();
        assertThat(origin.arrivalTime()).isNull();
        assertThat(delhi.arrivalDay()).isEqualTo(1);       // reaches New Delhi the next morning
        assertThat(delhi.departureTime()).isNull();
    }

    @Test
    void estimatedDistancesStartAtZeroRiseAndEndAtThePublishedTotal() {
        RoutePlan rajdhani = plan.routes().stream().filter(r -> r.trainNumber().equals("12951")).findFirst().orElseThrow();
        List<Integer> km = rajdhani.stops().stream().map(StopDraft::distanceKm).toList();

        assertThat(km.getFirst()).isZero();
        assertThat(km.getLast()).isEqualTo(1384);           // trains.json gives 1384 km
        assertThat(km).isSorted();
        assertThat(km).doesNotHaveDuplicates();
    }

    @Test
    void everyRejectionIsCounted() {
        int rejectedTimetables = plan.counts().getOrDefault("timetablesRejected", 0);
        int accepted = plan.counts().get("timetablesAccepted");
        // 6 trains read, 1 rejected for its number; the other 5 each end up accepted or rejected.
        assertThat(accepted + rejectedTimetables).isEqualTo(5);
    }
}
