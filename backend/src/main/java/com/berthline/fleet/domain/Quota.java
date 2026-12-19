package com.berthline.fleet.domain;

/** Which pool of inventory a seat belongs to. General and Tatkal never share a seat. */
public enum Quota {
    GENERAL, TATKAL
}
