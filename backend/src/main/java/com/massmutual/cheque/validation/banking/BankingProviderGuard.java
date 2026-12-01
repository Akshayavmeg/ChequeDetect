package com.massmutual.cheque.validation.banking;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/** Fails start-up if the mock banking provider is requested outside the dev/test profiles. */
@Component
public class BankingProviderGuard {

    private final Environment env;
    private final String provider;

    public BankingProviderGuard(Environment env, @Value("${app.banking.provider:none}") String provider) {
        this.env = env;
        this.provider = provider;
    }

    @PostConstruct
    void check() {
        if ("mock".equals(provider) && !env.acceptsProfiles(Profiles.of("dev", "test"))) {
            throw new IllegalStateException("app.banking.provider=mock is only allowed in the dev or test profile");
        }
    }
}
