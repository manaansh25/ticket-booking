package com.berthline.railway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.berthline.TestcontainersConfiguration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Proves the database itself rejects bad railway data, whatever the application does.
 * Each test runs in a transaction that is rolled back. PostgreSQL aborts a transaction
 * after an error, so the statement expected to fail is always the last one in a test.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class RailwaySchemaTests {

    @Autowired
    JdbcTemplate jdbc;

    // ---- stations -------------------------------------------------------------------------

    @Test
    void stationCodeIsUnique() {
        String code = uniqueCode();
        station(code);

        assertRejected(() -> station(code));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ndls", "N", "TOOLONGCODE", "ND LS", "ND-LS"})
    void stationCodeMustBeUppercaseAlphanumeric(String code) {
        assertRejected(() -> station(code));
    }

    @Test
    void coordinatesMustBeOnEarth() {
        assertRejected(() -> jdbc.update("""
                INSERT INTO station (code, name, latitude, longitude, created_at, updated_at)
                VALUES (?, 'Nowhere', 95.0, 10.0, now(), now())""", uniqueCode()));
    }

    // ---- trains ---------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"1", "123456", "ABCDE", "1234a", ""})
    void trainNumberMustBeFourOrFiveDigits(String number) {
        assertRejected(() -> train(number));
    }

    @Test
    void trainNumberIsUnique() {
        String number = uniqueTrainNumber();
        train(number);

        assertRejected(() -> train(number));
    }

    @Test
    void trainNeedsAKnownCategory() {
        assertRejected(() -> jdbc.update("""
                INSERT INTO train (number, name, category, created_at, updated_at)
                VALUES (?, 'Test Express', 'HYPERLOOP', now(), now())""", uniqueTrainNumber()));
    }

    // ---- route versions -------------------------------------------------------------------

    @Test
    void versionNumbersAreUniquePerTrain() {
        long train = train(uniqueTrainNumber());
        version(train, 1, "DRAFT", date("2026-01-01"), null);

        assertRejected(() -> version(train, 1, "DRAFT", date("2026-01-01"), null));
    }

    @Test
    void effectiveToCannotBeBeforeEffectiveFrom() {
        long train = train(uniqueTrainNumber());

        assertRejected(() -> version(train, 1, "DRAFT", date("2026-06-01"), date("2026-05-31")));
    }

    @Test
    void publishedTimetablesOfOneTrainMayNotOverlap() {
        long train = train(uniqueTrainNumber());
        version(train, 1, "PUBLISHED", date("2026-01-01"), date("2026-06-30"));

        // Allowed: a draft overlapping anything, retired history, and a published version that
        // starts the day after the first ends (open-ended).
        assertThatCode(() -> {
            version(train, 2, "DRAFT", date("2026-03-01"), date("2026-09-01"));
            version(train, 3, "RETIRED", date("2026-02-01"), date("2026-04-01"));
            version(train, 4, "PUBLISHED", date("2026-07-01"), null);
        }).doesNotThrowAnyException();

        // Rejected: overlaps both published versions.
        assertRejected(() -> version(train, 5, "PUBLISHED", date("2026-06-15"), date("2026-08-01")));
    }

    @Test
    void differentTrainsMayPublishForTheSameDates() {
        long first = train(uniqueTrainNumber());
        long second = train(uniqueTrainNumber());
        version(first, 1, "PUBLISHED", date("2026-01-01"), null);

        assertThatCode(() -> version(second, 1, "PUBLISHED", date("2026-01-01"), null))
                .doesNotThrowAnyException();
    }

    @Test
    void anOpenEndedPublishedVersionBlocksEveryLaterPublishedOne() {
        long train = train(uniqueTrainNumber());
        version(train, 1, "PUBLISHED", date("2026-01-01"), null);

        assertRejected(() -> version(train, 2, "PUBLISHED", date("2030-01-01"), date("2030-12-31")));
    }

    // ---- route stops ----------------------------------------------------------------------

    @Test
    void anOvernightRouteIsStoredAndStopsFollowTheirVersionWhenDeleted() {
        long version = draftVersion();
        long delhi = station(uniqueCode());
        long agra = station(uniqueCode());
        long jhansi = station(uniqueCode());
        long bhopal = station(uniqueCode());

        // Leaves 22:00; halts at Agra across midnight (23:58 -> 00:03); arrives Bhopal day 1.
        stop(version, 0, delhi, null, null, "22:00", 0, 0);
        stop(version, 1, agra, "23:58", 0, "00:03", 1, 200);
        stop(version, 2, jhansi, "02:15", 1, "02:20", 1, 400);
        stop(version, 3, bhopal, "05:30", 1, null, null, 700);

        assertThat(count("route_stop", version)).isEqualTo(4);
        jdbc.update("DELETE FROM route_version WHERE id = ?", version);
        assertThat(count("route_stop", version)).isZero();
    }

    @Test
    void positionInARouteIsUnique() {
        long version = draftVersion();
        stop(version, 0, station(uniqueCode()), null, null, "10:00", 0, 0);

        assertRejected(() -> stop(version, 0, station(uniqueCode()), "11:00", 0, "11:05", 0, 50));
    }

    @Test
    void aStationAppearsOnlyOnceInARoute() {
        long version = draftVersion();
        long station = station(uniqueCode());
        stop(version, 0, station, null, null, "10:00", 0, 0);

        assertRejected(() -> stop(version, 1, station, "11:00", 0, "11:05", 0, 50));
    }

    @Test
    void aStopNeedsAtLeastOneTime() {
        long version = draftVersion();

        assertRejected(() -> stop(version, 0, station(uniqueCode()), null, null, null, null, 0));
    }

    @Test
    void aTimeNeedsItsDayAndTheOtherWayAround() {
        long version = draftVersion();

        assertRejected(() -> jdbc.update("""
                INSERT INTO route_stop (route_version_id, seq, station_id, departure_time, distance_km)
                VALUES (?, 0, ?, '10:00', 0)""", version, station(uniqueCode())));
    }

    @Test
    void aTrainCannotDepartBeforeItArrives() {
        long version = draftVersion();

        assertRejected(() -> stop(version, 1, station(uniqueCode()), "10:30", 0, "10:10", 0, 100));
    }

    @Test
    void departureOnAnEarlierDayThanArrivalIsRejected() {
        long version = draftVersion();

        assertRejected(() -> stop(version, 1, station(uniqueCode()), "01:00", 1, "23:00", 0, 100));
    }

    @Test
    void distanceCannotBeNegative() {
        long version = draftVersion();

        assertRejected(() -> stop(version, 0, station(uniqueCode()), null, null, "10:00", 0, -1));
    }

    @Test
    void aStopCannotPointAtAMissingStation() {
        long version = draftVersion();

        assertRejected(() -> stop(version, 0, Long.MAX_VALUE, null, null, "10:00", 0, 0));
    }

    // ---- helpers --------------------------------------------------------------------------

    private static void assertRejected(Runnable statement) {
        assertThatThrownBy(statement::run).isInstanceOf(DataIntegrityViolationException.class);
    }

    private long station(String code) {
        return jdbc.queryForObject("""
                INSERT INTO station (code, name, created_at, updated_at)
                VALUES (?, ?, now(), now()) RETURNING id""", Long.class, code, "Station " + code);
    }

    private long train(String number) {
        return jdbc.queryForObject("""
                INSERT INTO train (number, name, category, created_at, updated_at)
                VALUES (?, 'Test Express', 'EXPRESS', now(), now()) RETURNING id""", Long.class, number);
    }

    private long version(long train, int number, String status, LocalDate from, LocalDate to) {
        return jdbc.queryForObject("""
                INSERT INTO route_version (train_id, version_no, status, running_days, effective_from,
                                           effective_to, created_at, updated_at)
                VALUES (?, ?, ?, 127, ?, ?, now(), now()) RETURNING id""",
                Long.class, train, number, status, from, to);
    }

    private long draftVersion() {
        return version(train(uniqueTrainNumber()), 1, "DRAFT", date("2026-01-01"), null);
    }

    private void stop(long version, int seq, long station, String arrival, Integer arrivalDay,
            String departure, Integer departureDay, int km) {
        jdbc.update("""
                INSERT INTO route_stop (route_version_id, seq, station_id, arrival_time, arrival_day,
                                        departure_time, departure_day, distance_km)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                version, seq, station,
                arrival == null ? null : LocalTime.parse(arrival), arrivalDay,
                departure == null ? null : LocalTime.parse(departure), departureDay, km);
    }

    private int count(String table, long version) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE route_version_id = ?",
                Integer.class, version);
    }

    private static LocalDate date(String iso) {
        return LocalDate.parse(iso);
    }

    private static String uniqueCode() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase();
    }

    // A counter, not random numbers, so two trains in one test can never collide.
    private static final AtomicInteger NEXT_TRAIN = new AtomicInteger(10000);

    private static String uniqueTrainNumber() {
        return String.valueOf(NEXT_TRAIN.getAndIncrement());
    }
}
