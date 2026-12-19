package com.berthline.railway.domain;

public enum RouteStatus {
    /** Being prepared; may be edited freely and is never used for search or booking. */
    DRAFT,
    /** In service for its date range; immutable. */
    PUBLISHED,
    /** History; kept because past bookings refer to it. */
    RETIRED
}
