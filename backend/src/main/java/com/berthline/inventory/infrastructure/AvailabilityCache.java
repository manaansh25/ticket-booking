package com.berthline.inventory.infrastructure;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Short-lived Redis cache of class-wise availability. Each run has a version number in Redis; every
 * committed seat change increments it, so all cached answers for the run stop matching at once
 * (they simply age out). Any Redis failure means "no cache": the database answers instead.
 */
@Component
public class AvailabilityCache {

    private static final Duration TTL = Duration.ofSeconds(15);
    private static final Duration VERSION_TTL = Duration.ofDays(2);
    private static final Logger log = LoggerFactory.getLogger(AvailabilityCache.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public AvailabilityCache(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public Optional<List<InventoryQueries.ClassCount>> get(long runId, String quota, int fromSeq, int toSeq) {
        try {
            String cached = redis.opsForValue().get(key(runId, quota, fromSeq, toSeq));
            return cached == null ? Optional.empty()
                    : Optional.of(json.readValue(cached, new TypeReference<List<InventoryQueries.ClassCount>>() { }));
        } catch (DataAccessException ex) {
            log.debug("Availability cache unavailable: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    public void put(long runId, String quota, int fromSeq, int toSeq, List<InventoryQueries.ClassCount> counts) {
        try {
            redis.opsForValue().set(key(runId, quota, fromSeq, toSeq), json.writeValueAsString(counts), TTL);
        } catch (DataAccessException ex) {
            log.debug("Availability cache unavailable: {}", ex.getMessage());
        }
    }

    /** Makes every cached answer for the run obsolete. */
    public void invalidate(long runId) {
        String versionKey = "runver:" + runId;
        redis.opsForValue().increment(versionKey);
        redis.expire(versionKey, VERSION_TTL);
    }

    private String key(long runId, String quota, int fromSeq, int toSeq) {
        String version = redis.opsForValue().get("runver:" + runId);
        return "avail:" + runId + ":v" + (version == null ? "0" : version) + ":" + quota + ":" + fromSeq + ":" + toSeq;
    }
}
