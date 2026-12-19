package com.berthline.railway.application;

import com.berthline.railway.RailwayLookup;
import com.berthline.railway.domain.Train;
import com.berthline.railway.infrastructure.TrainRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class RailwayLookupService implements RailwayLookup {

    private final TrainRepository trains;

    RailwayLookupService(TrainRepository trains) {
        this.trains = trains;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TrainInfo> train(long id) {
        return trains.findById(id).map(RailwayLookupService::info);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TrainInfo> activeTrains() {
        return trains.findAll(Sort.by("number")).stream().filter(Train::isActive).map(RailwayLookupService::info).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<TrainInfo> lockTrain(long id) {
        return trains.findByIdForUpdate(id).map(RailwayLookupService::info);
    }

    private static TrainInfo info(Train t) {
        return new TrainInfo(t.getId(), t.getNumber(), t.getName(), t.getCategory().name(), t.isActive());
    }
}
