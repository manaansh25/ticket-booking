package com.berthline.shared.ratelimit;

import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Fixed-window counters in Redis. Fails open: if Redis is unreachable the request is allowed and
 * the problem logged, because a rate limit protects capacity, never correctness.
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    // Increment and start the window in one atomic step, so a counter can never live forever.
    private static final DefaultRedisScript<Long> COUNT = new DefaultRedisScript<>("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return n
            """, Long.class);

    private final StringRedisTemplate redis;

    RateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** Records an attempt under {@code key}; false when it exceeds {@code max} within {@code window}. */
    public boolean tryAcquire(String key, int max, Duration window) {
        try {
            Long attempts = redis.execute(COUNT, List.of("ratelimit:" + key), String.valueOf(window.toMillis()));
            return attempts == null || attempts <= max;
        } catch (DataAccessException ex) {
            log.warn("Rate limit for {} skipped, Redis unavailable: {}", key, ex.getMessage());
            return true;
        }
    }
}
