package com.berthline.inventory.infrastructure;

import com.berthline.inventory.domain.SeatsChanged;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * After a seat change commits: obsolete the run's cached availability and tell every server, through a
 * Redis channel, so each can notify its own seat-map listeners. If Redis is unreachable, this server
 * still notifies its own listeners; other servers' pages catch up by polling.
 */
@Configuration(proxyBeanMethods = false)
public class SeatChangeRelay {

    private static final String CHANNEL_PREFIX = "seats:";
    private static final Logger log = LoggerFactory.getLogger(SeatChangeRelay.class);

    private final StringRedisTemplate redis;
    private final AvailabilityCache cache;
    private final SeatEventStream stream;

    SeatChangeRelay(StringRedisTemplate redis, AvailabilityCache cache, SeatEventStream stream) {
        this.redis = redis;
        this.cache = cache;
        this.stream = stream;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void afterCommit(SeatsChanged event) {
        try {
            cache.invalidate(event.runId());
            redis.convertAndSend(CHANNEL_PREFIX + event.runId(), String.valueOf(event.runId()));
        } catch (DataAccessException ex) {
            log.warn("Redis unavailable; notifying only this server's seat-map listeners: {}", ex.getMessage());
            stream.broadcast(event.runId());
        }
    }

    /** Receives seat changes from every server (this one included) and passes them to local listeners. */
    @Bean
    RedisMessageListenerContainer seatChangeListener(RedisConnectionFactory connections) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connections);
        container.addMessageListener((message, pattern) -> {
            String channel = new String(message.getChannel());
            try {
                stream.broadcast(Long.parseLong(channel.substring(CHANNEL_PREFIX.length())));
            } catch (NumberFormatException ex) {
                log.warn("Ignoring message on unexpected channel {}", channel);
            }
        }, new PatternTopic(CHANNEL_PREFIX + "*"));
        return container;
    }
}
