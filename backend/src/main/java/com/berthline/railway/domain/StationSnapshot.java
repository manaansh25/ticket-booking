package com.berthline.railway.domain;

import java.math.BigDecimal;

/** A plain copy of a station for the audit trail (never the JPA entity itself). */
public record StationSnapshot(Long id, String code, String name, String state,
        BigDecimal latitude, BigDecimal longitude, boolean active, int version) {

    public static StationSnapshot of(Station s) {
        return new StationSnapshot(s.getId(), s.getCode(), s.getName(), s.getState(),
                s.getLatitude(), s.getLongitude(), s.isActive(), s.getVersion());
    }
}
