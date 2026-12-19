package com.berthline.railway;

import java.util.List;
import java.util.Optional;

/**
 * What other modules may ask the railway module. Its implementation and everything else in
 * this module stays internal (checked by ModularityTests).
 */
public interface RailwayLookup {

    /** {@code category} is the train category's name, e.g. "RAJDHANI". */
    record TrainInfo(long id, String number, String name, String category, boolean active) {
    }

    Optional<TrainInfo> train(long id);

    /** Every active train, ordered by number. */
    List<TrainInfo> activeTrains();

    /**
     * Finds the train and locks its row until the caller's transaction ends, so work that numbers
     * versions per train cannot race. Must be called inside a transaction.
     */
    Optional<TrainInfo> lockTrain(long id);
}
