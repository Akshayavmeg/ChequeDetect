package com.massmutual.cheque.validation;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Fixed business clock (28 Nov 2026, IST) so date-dependent integration tests are deterministic. */
@TestConfiguration
public class TestClockConfig {
    @Bean
    @Primary
    Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-11-28T06:30:00Z"), ZoneId.of("Asia/Kolkata"));
    }
}
