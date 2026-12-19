package com.sylmel.shared;

import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

    @Bean
    Clock clock() {
        // Match PostgreSQL TIMESTAMPTZ microsecond precision so in-memory Instant values equal persisted ones.
        return Clock.tick(Clock.systemUTC(), Duration.ofNanos(1_000));
    }
}
