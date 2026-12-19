package com.berthline.auth.infrastructure;

import com.berthline.shared.config.SecurityProperties;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Fixed-window counter of sign-in attempts per (client address, email). If Redis is
 * unavailable it lets the attempt through: Redis never decides correctness here.
 */
@Component
public class LoginRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(LoginRateLimiter.class);

    // Increment and set the expiry in one atomic step, so a counter can never live forever.
    private static final DefaultRedisScript<Long> COUNT = new DefaultRedisScript<>("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return n
            """, Long.class);

    private final StringRedisTemplate redis;
    private final SecurityProperties properties;

    LoginRateLimiter(StringRedisTemplate redis, SecurityProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    /** Records an attempt and says whether it is still within the limit. */
    public boolean tryAcquire(String clientAddress, String email) {
        try {
            Long attempts = redis.execute(COUNT, List.of(key(clientAddress, email)),
                    String.valueOf(properties.loginWindow().toMillis()));
            return attempts == null || attempts <= properties.loginMaxAttempts();
        } catch (DataAccessException ex) {
            log.warn("Login rate limit skipped, Redis unavailable: {}", ex.getMessage());
            return true;
        }
    }

    public void reset(String clientAddress, String email) {
        try {
            redis.delete(key(clientAddress, email));
        } catch (DataAccessException ex) {
            log.warn("Could not reset login counter: {}", ex.getMessage());
        }
    }

    private static String key(String clientAddress, String email) {
        return "login:" + clientAddress + ":" + email;
    }
}
