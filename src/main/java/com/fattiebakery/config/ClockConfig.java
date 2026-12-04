package com.fattiebakery.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * One Clock for the whole app, pinned to Vietnam time.
 * Render runs in UTC, while admins type discount start/end dates in Vietnam time.
 * Injecting a Clock also lets tests freeze "now" (Clock.fixed(...)).
 */
@Configuration
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.system(ZoneId.of("Asia/Ho_Chi_Minh"));
    }
}
