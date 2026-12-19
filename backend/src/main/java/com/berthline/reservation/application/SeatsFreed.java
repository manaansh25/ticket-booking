package com.berthline.reservation.application;

/** Places of a run, class and quota were given up (expiry, release, failed payment). Handled after commit. */
record SeatsFreed(long runId, String travelClass, String quota) {
}
