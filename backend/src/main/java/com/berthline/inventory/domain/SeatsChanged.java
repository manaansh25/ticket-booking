package com.berthline.inventory.domain;

/** Seats of a run were held, confirmed or freed. Published inside the transaction, acted on after commit. */
public record SeatsChanged(long runId) {
}
