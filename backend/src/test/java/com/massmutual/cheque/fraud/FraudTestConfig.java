package com.massmutual.cheque.fraud;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces the HTTP client to the AI service with a scripted one: no network, no image analysis, nothing leaves the test JVM. */
@TestConfiguration
public class FraudTestConfig {
    static final FraudFx.Ai AI = new FraudFx.Ai();

    @Bean
    @Primary
    FraudAiClient scriptedFraudAi() { return AI; }
}
