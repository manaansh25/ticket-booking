package com.berthline;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Boots the full application against Testcontainers PostgreSQL + Redis and checks
 * that Flyway ran and the btree_gist extension exists.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ApplicationContextTests {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void contextLoadsAndFlywayAppliedBaseline() {
        Integer applied = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success", Integer.class);
        assertThat(applied).isEqualTo(1);

        Integer ext = jdbc.queryForObject(
                "SELECT count(*) FROM pg_extension WHERE extname = 'btree_gist'", Integer.class);
        assertThat(ext).isEqualTo(1);
    }
}
