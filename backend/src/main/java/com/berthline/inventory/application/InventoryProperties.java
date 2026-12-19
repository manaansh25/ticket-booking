package com.berthline.inventory.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code berthline.inventory}.
 *
 * @param runDaysAhead  how many days of runs to keep generated ahead of today
 * @param runDaysBehind how many past origin dates to keep generating (overnight trains started yesterday
 *                      are still on the way and still searchable for later stations)
 * @param bookingOpensDaysBefore advance reservation period: booking for a run opens this many days before it
 */
@ConfigurationProperties("berthline.inventory")
public record InventoryProperties(int runDaysAhead, int runDaysBehind, int bookingOpensDaysBefore) {
}
