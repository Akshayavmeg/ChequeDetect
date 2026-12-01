package com.massmutual.cheque.dto;

import java.time.OffsetDateTime;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * OCR state of one cheque. {@code result} is the validated AI response (null until OCR_COMPLETED). It contains
 * extraction output and a manual-review RECOMMENDATION only - never an approve/reject decision.
 */
public record OcrResultResponse(
        UUID chequeId,
        String status,
        String errorCode,
        boolean retryable,
        OffsetDateTime processedAt,
        Boolean manualReviewRecommended,
        JsonNode result) {}
