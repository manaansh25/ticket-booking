package com.berthline.railway;

import static org.assertj.core.api.Assertions.assertThat;

import com.berthline.railway.domain.RouteRules;
import com.berthline.railway.domain.StopDraft;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The cross-stop rules, without a database. */
class RouteRulesTests {

    private static StopDraft origin(String code, String departs) {
        return new StopDraft(code, null, null, LocalTime.parse(departs), 0, 0, true, true);
    }

    private static StopDraft halt(String code, String arrives, int arrivalDay, String departs, int departureDay, int km) {
        return new StopDraft(code, LocalTime.parse(arrives), arrivalDay, LocalTime.parse(departs), departureDay, km, true, true);
    }

    private static StopDraft terminus(String code, String arrives, int day, int km) {
        return new StopDraft(code, LocalTime.parse(arrives), day, null, null, km, true, true);
    }

    @Test
    void aValidOvernightRouteHasNoIssues() {
        List<StopDraft> route = List.of(
                origin("NDLS", "22:00"),
                halt("AGC", "23:58", 0, "00:03", 1, 195),   // halt crosses midnight
                halt("GWL", "01:30", 1, "01:35", 1, 313),
                terminus("BPL", "07:10", 1, 702));

        assertThat(RouteRules.check(route)).isEmpty();
    }

    @Test
    void aRouteNeedsTwoStops() {
        assertThat(RouteRules.check(List.of(origin("NDLS", "10:00")))).containsExactly("A route needs at least two stops.");
    }

    @Test
    void endsOfTheRouteHaveTheRightTimes() {
        List<StopDraft> route = List.of(
                halt("NDLS", "09:50", 0, "10:00", 0, 0),
                new StopDraft("AGC", null, null, LocalTime.parse("12:00"), 0, 195, true, true),
                halt("BPL", "18:00", 0, "18:10", 0, 700));

        assertThat(RouteRules.check(route)).containsExactlyInAnyOrder(
                "Stop 1 (NDLS): the first stop has no arrival time.",
                "Stop 2 (AGC): an intermediate stop needs both arrival and departure times.",
                "Stop 3 (BPL): the last stop has no departure time.");
    }

    @Test
    void timeMustNotRunBackwards() {
        List<StopDraft> route = List.of(
                origin("NDLS", "22:00"),
                halt("AGC", "00:10", 0, "00:15", 0, 195),   // forgot that this is the next day
                terminus("BPL", "07:10", 1, 702));

        assertThat(RouteRules.check(route))
                .containsExactly("Stop 2 (AGC): arrives before the train left the previous stop. Check the times and days.");
    }

    @Test
    void aStopCannotDepartBeforeItArrives() {
        List<StopDraft> route = List.of(origin("NDLS", "08:00"), halt("AGC", "11:00", 0, "10:50", 0, 195),
                terminus("BPL", "18:00", 0, 700));

        assertThat(RouteRules.check(route)).contains("Stop 2 (AGC): departs before it arrives.");
    }

    @Test
    void distancesNeverDecreaseAndStartAtZero() {
        List<StopDraft> route = List.of(
                new StopDraft("NDLS", null, null, LocalTime.parse("08:00"), 0, 5, true, true),
                halt("AGC", "11:00", 0, "11:05", 0, 195),
                terminus("BPL", "18:00", 0, 150));

        assertThat(RouteRules.check(route)).containsExactlyInAnyOrder(
                "Stop 1 (NDLS): the first stop is at distance 0.",
                "Stop 3 (BPL): the distance is less than at the previous stop.");
    }

    @Test
    void aStationCannotRepeat() {
        List<StopDraft> route = List.of(origin("NDLS", "08:00"), halt("AGC", "11:00", 0, "11:05", 0, 195),
                terminus("NDLS", "18:00", 0, 390));

        assertThat(RouteRules.check(route)).contains("Stop 3 (NDLS): the station already appears earlier in the route.");
    }

    @Test
    void aTimeWithoutItsDayIsReported() {
        List<StopDraft> route = List.of(new StopDraft("NDLS", null, null, LocalTime.parse("08:00"), null, 0, true, true),
                terminus("AGC", "11:00", 0, 195));

        assertThat(RouteRules.check(route)).contains("Stop 1 (NDLS): each time needs its day, and each day its time.");
    }
}
