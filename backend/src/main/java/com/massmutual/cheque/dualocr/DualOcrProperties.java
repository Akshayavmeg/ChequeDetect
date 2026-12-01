package com.massmutual.cheque.dualocr;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * EXPERIMENTAL Dual-OCR comparison. enabled ships FALSE: while false no endpoint does any work, no call leaves this process, and the standard OCR workflow is
 * exactly as before. apiKey comes from the environment only and is never returned or logged.
 */
@ConfigurationProperties(prefix = "app.ocr.dual")
public record DualOcrProperties(boolean enabled, String baseUrl, String apiKey, int connectTimeoutMs, int readTimeoutMs) {}
