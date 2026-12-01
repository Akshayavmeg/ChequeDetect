package com.massmutual.cheque.validation;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ValidationConfig {

    /** Business clock in the configured zone. Tests replace it with a fixed clock. */
    @Bean
    public Clock validationClock(ValidationProperties props) {
        return Clock.system(ZoneId.of(props.timeZone()));
    }
}
