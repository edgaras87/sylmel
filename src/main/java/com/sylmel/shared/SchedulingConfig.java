package com.sylmel.shared;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(
        name = "sylmel.inventory.expiry-sweep-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class SchedulingConfig {}
