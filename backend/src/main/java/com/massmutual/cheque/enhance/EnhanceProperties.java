package com.massmutual.cheque.enhance;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * EXPERIMENTAL OCR enhancement pipeline (OpenCV variants, optional Tesseract fallback, anchor-based payee candidates). Every flag ships FALSE: while enabled=false no endpoint does any work
 * and nothing leaves this process. preprocessingEnabled / tesseractEnabled gate the optional parts separately. apiKey comes from the environment only.
 */
@ConfigurationProperties(prefix = "app.ocr.enhance")
public record EnhanceProperties(boolean enabled, boolean preprocessingEnabled, boolean tesseractEnabled, List<String> variants, String baseUrl, String apiKey, int connectTimeoutMs, int readTimeoutMs) {
    public static final List<String> KNOWN = List.of("original", "deskew", "denoise", "contrast", "adaptive", "combined");

    /** The image variants to read: just the original unless preprocessing is enabled. Unknown names are dropped. */
    public List<String> effectiveVariants() {
        if (!preprocessingEnabled || variants == null || variants.isEmpty()) return List.of("original");
        return variants.stream().map(String::trim).filter(KNOWN::contains).distinct().toList();
    }
}
