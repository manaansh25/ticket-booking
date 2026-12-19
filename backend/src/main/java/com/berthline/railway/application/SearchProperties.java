package com.berthline.railway.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param maxDaysAhead how far ahead journeys can be searched (the advance reservation period) */
@ConfigurationProperties("berthline.search")
public record SearchProperties(int maxDaysAhead) {
}
