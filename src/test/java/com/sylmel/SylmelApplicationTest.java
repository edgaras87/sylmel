package com.sylmel;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.ZoneOffset;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class SylmelApplicationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Flyway flyway;

    @Autowired
    private Clock clock;

    @Test
    void contextBootsWithPostgreSql16AndFlyway() {
        String version = jdbcTemplate.queryForObject("SELECT version()", String.class);

        assertThat(version).contains("PostgreSQL 16");
        assertThat(flyway).isNotNull();
    }

    @Test
    void clockBeanIsConfiguredInUtc() {
        assertThat(clock).isNotNull();
        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
    }
}
