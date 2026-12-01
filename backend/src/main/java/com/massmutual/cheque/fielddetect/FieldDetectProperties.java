package com.massmutual.cheque.fielddetect;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** EXPERIMENTAL field localisation (the detector only LOCATES fields; it never reads text). enabled ships FALSE. apiKey comes from the environment only. */
@ConfigurationProperties(prefix = "app.ocr.yolo")
public record FieldDetectProperties(boolean enabled, String baseUrl, String apiKey, int connectTimeoutMs, int readTimeoutMs) {}
