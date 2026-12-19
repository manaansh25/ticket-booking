package com.berthline.railway.domain;

/** A plain copy of a train for the audit trail. */
public record TrainSnapshot(Long id, String number, String name, TrainCategory category,
        boolean active, int version) {

    public static TrainSnapshot of(Train t) {
        return new TrainSnapshot(t.getId(), t.getNumber(), t.getName(), t.getCategory(), t.isActive(), t.getVersion());
    }
}
