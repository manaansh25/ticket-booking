package com.berthline.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.berthline.inventory.infrastructure.AvailabilityCache;
import com.berthline.inventory.infrastructure.InventoryQueries;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

/** With Redis unreachable the cache simply misses: availability still comes from the database. */
class AvailabilityCacheFailureTests {

    private LettuceConnectionFactory unreachable;
    private AvailabilityCache cache;

    @BeforeEach
    void pointAtNothing() {
        LettuceClientConfiguration client = LettuceClientConfiguration.builder()
                .commandTimeout(Duration.ofMillis(300))
                .clientOptions(ClientOptions.builder()
                        .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofMillis(300)).build()).build())
                .build();
        unreachable = new LettuceConnectionFactory(new RedisStandaloneConfiguration("localhost", 1), client);
        unreachable.afterPropertiesSet();
        unreachable.start();
        cache = new AvailabilityCache(new StringRedisTemplate(unreachable), JsonMapper.builder().build());
    }

    @AfterEach
    void close() {
        unreachable.destroy();
    }

    @Test
    void readsMissAndWritesAreSkippedWithoutErrors() {
        assertThat(cache.get(1, "GENERAL", 0, 4)).isEmpty();
        assertThatCode(() -> cache.put(1, "GENERAL", 0, 4, List.of(new InventoryQueries.ClassCount("SL", 5, 2, 5, 0))))
                .doesNotThrowAnyException();
    }
}
