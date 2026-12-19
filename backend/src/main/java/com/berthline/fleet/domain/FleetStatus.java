package com.berthline.fleet.domain;

/** Lifecycle shared by layouts (DRAFT, ACTIVE, RETIRED) and compositions (DRAFT, PUBLISHED, RETIRED). */
public enum FleetStatus {
    DRAFT, ACTIVE, PUBLISHED, RETIRED
}
