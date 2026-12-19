/**
 * Train runs and journey-segment seat inventory.
 *
 * <p>Deliberate exception to "modules talk through APIs": inventory reads (never writes) the
 * railway and fleet tables directly in SQL, because availability and seat maps are joins over
 * timetables, seats and allocations that must run as single queries. Foreign keys tie the tables
 * together, so these reads cannot see inconsistent data.
 */
package com.berthline.inventory;
