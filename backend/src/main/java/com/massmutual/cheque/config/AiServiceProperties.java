package com.massmutual.cheque.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Internal AI service. apiKey comes from the environment only and is never returned to a client or logged. */
@ConfigurationProperties(prefix = "app.ai")
public record AiServiceProperties(
        String baseUrl, String apiKey, int connectTimeoutMs, int readTimeoutMs, int staleAfterSeconds) {}
