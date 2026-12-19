package com.berthline.inventory.domain;

/** What a seat looks like to a passenger choosing seats for one journey segment and quota. */
public enum SeatState {
    /** Free for the whole requested segment. */
    AVAILABLE,
    /** Confirmed for a passenger whose journey overlaps the requested segment. */
    BOOKED,
    /** Temporarily held by someone checking out; may become free when the hold expires. */
    HELD,
    /** Belongs to the other quota (General vs Tatkal) and cannot be chosen here. */
    OTHER_QUOTA,
    /** Shared by RAC passengers; not offered as a confirmed seat. */
    RAC_BERTH
}
