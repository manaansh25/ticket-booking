package com.berthline.railway.application;

import com.berthline.railway.domain.RailwayError;
import com.berthline.railway.domain.Station;
import com.berthline.railway.domain.StationSnapshot;
import com.berthline.railway.infrastructure.StationRepository;
import com.berthline.shared.audit.AuditService;
import com.berthline.shared.error.ApiException;
import com.berthline.shared.error.CommonError;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Locale;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StationAdminService {

    private final StationRepository stations;
    private final AuditService audit;
    private final Clock clock;

    StationAdminService(StationRepository stations, AuditService audit, Clock clock) {
        this.stations = stations;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public Station create(String code, String name, String state, BigDecimal latitude, BigDecimal longitude) {
        requireBothOrNeitherCoordinate(latitude, longitude);
        String normalised = code.strip().toUpperCase(Locale.ROOT);
        if (stations.existsByCode(normalised)) {
            throw codeTaken(normalised);
        }
        Station station = new Station(normalised, name.strip(), blankToNull(state), latitude, longitude, clock.instant());
        try {
            // Flush now: the unique index is the real guard if two admins create the same code at once.
            stations.saveAndFlush(station);
        } catch (DataIntegrityViolationException ex) {
            throw codeTaken(normalised);
        }
        audit.record("STATION_CREATED", "STATION", station.getId(), null, StationSnapshot.of(station));
        return station;
    }

    /** {@code expectedVersion} is the version the admin was looking at; a mismatch means someone else edited it. */
    @Transactional
    public Station update(long id, int expectedVersion, String name, String state,
            BigDecimal latitude, BigDecimal longitude, boolean active) {
        requireBothOrNeitherCoordinate(latitude, longitude);
        Station station = find(id);
        if (station.getVersion() != expectedVersion) {
            throw changedByAnotherAdmin();
        }
        StationSnapshot before = StationSnapshot.of(station);
        station.update(name.strip(), blankToNull(state), latitude, longitude, active, clock.instant());
        stations.flush(); // raises the optimistic-lock conflict now, and assigns the new version
        audit.record("STATION_UPDATED", "STATION", id, before, StationSnapshot.of(station));
        return station;
    }

    @Transactional
    public void delete(long id) {
        Station station = find(id);
        StationSnapshot before = StationSnapshot.of(station);
        stations.delete(station);
        try {
            stations.flush();
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(RailwayError.STATION_IN_USE,
                    "This station is part of a route. Deactivate it instead of deleting it.");
        }
        audit.record("STATION_DELETED", "STATION", id, before, null);
    }

    @Transactional(readOnly = true)
    public Station get(long id) {
        return find(id);
    }

    @Transactional(readOnly = true)
    public Page<Station> list(String query, Boolean active, int page, int size) {
        return stations.findAll(StationRepository.matching(query, active),
                PageRequest.of(page, size, Sort.by("code")));
    }

    private Station find(long id) {
        return stations.findById(id)
                .orElseThrow(() -> new ApiException(RailwayError.STATION_NOT_FOUND, "No station with this id."));
    }

    private static ApiException codeTaken(String code) {
        return new ApiException(RailwayError.STATION_CODE_TAKEN, "A station with code " + code + " already exists.");
    }

    static ApiException changedByAnotherAdmin() {
        return new ApiException(CommonError.CONFLICT,
                "This record was changed by someone else. Reload it and try again.");
    }

    private static void requireBothOrNeitherCoordinate(BigDecimal latitude, BigDecimal longitude) {
        if ((latitude == null) != (longitude == null)) {
            throw new ApiException(CommonError.VALIDATION_FAILED, "Give both latitude and longitude, or neither.");
        }
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
