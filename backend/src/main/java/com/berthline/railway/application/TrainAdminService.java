package com.berthline.railway.application;

import com.berthline.railway.domain.RailwayError;
import com.berthline.railway.domain.Train;
import com.berthline.railway.domain.TrainCategory;
import com.berthline.railway.domain.TrainSnapshot;
import com.berthline.railway.infrastructure.TrainRepository;
import com.berthline.shared.audit.AuditService;
import com.berthline.shared.error.ApiException;
import java.time.Clock;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TrainAdminService {

    private final TrainRepository trains;
    private final AuditService audit;
    private final Clock clock;

    TrainAdminService(TrainRepository trains, AuditService audit, Clock clock) {
        this.trains = trains;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public Train create(String number, String name, TrainCategory category) {
        String normalised = number.strip();
        if (trains.existsByNumber(normalised)) {
            throw numberTaken(normalised);
        }
        Train train = new Train(normalised, name.strip(), category, clock.instant());
        try {
            // Flush now: the unique index is the real guard if two admins create the same number at once.
            trains.saveAndFlush(train);
        } catch (DataIntegrityViolationException ex) {
            throw numberTaken(normalised);
        }
        audit.record("TRAIN_CREATED", "TRAIN", train.getId(), null, TrainSnapshot.of(train));
        return train;
    }

    @Transactional
    public Train update(long id, int expectedVersion, String name, TrainCategory category, boolean active) {
        Train train = find(id);
        if (train.getVersion() != expectedVersion) {
            throw StationAdminService.changedByAnotherAdmin();
        }
        TrainSnapshot before = TrainSnapshot.of(train);
        train.update(name.strip(), category, active, clock.instant());
        trains.flush();
        audit.record("TRAIN_UPDATED", "TRAIN", id, before, TrainSnapshot.of(train));
        return train;
    }

    @Transactional
    public void delete(long id) {
        Train train = find(id);
        TrainSnapshot before = TrainSnapshot.of(train);
        trains.delete(train);
        try {
            trains.flush();
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(RailwayError.TRAIN_IN_USE,
                    "This train has route versions. Deactivate it instead of deleting it.");
        }
        audit.record("TRAIN_DELETED", "TRAIN", id, before, null);
    }

    @Transactional(readOnly = true)
    public Train get(long id) {
        return find(id);
    }

    @Transactional(readOnly = true)
    public Page<Train> list(String query, Boolean active, int page, int size) {
        return trains.findAll(TrainRepository.matching(query, active),
                PageRequest.of(page, size, Sort.by("number")));
    }

    private Train find(long id) {
        return trains.findById(id)
                .orElseThrow(() -> new ApiException(RailwayError.TRAIN_NOT_FOUND, "No train with this id."));
    }

    private static ApiException numberTaken(String number) {
        return new ApiException(RailwayError.TRAIN_NUMBER_TAKEN, "A train with number " + number + " already exists.");
    }
}
