package com.massmutual.cheque.dualocr;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Experimental Dual-OCR API shapes. They carry personal values (the operator must see them): never log them. There is deliberately no merged value, ranking, score or recommendation. */
public final class DualOcrDtos {
    private DualOcrDtos() {}

    public record Status(boolean enabled, String architecture, String baseline, String candidate) {}

    public record Model(String recogniser, String recogniserSha256, String detector, String detectorSha256, String version, String note, String engineUsed) {}

    /** model identity + the model's complete, unmodified extraction (the same shape as the production OCR result). */
    public record Side(Model model, JsonNode extraction) {}

    public record SelectionView(String field, String source, int confirmationVersion, String selectedBy, OffsetDateTime selectedAt) {}

    /** status: DISABLED | NOT_RUN | COMPLETED | FAILED. */
    public record RunView(UUID chequeId, String status, UUID runId, Integer runNumber, String architecture, OffsetDateTime startedAt, OffsetDateTime completedAt,
            String errorCode, Side baseline, Side candidate, JsonNode sharedDetection, List<SelectionView> selections, String notice) {}

    /** source: BASELINE | CANDIDATE | MANUAL (value only for MANUAL). expectedVersion = the confirmation version the client saw (0 if none). */
    public record SelectRequest(UUID runId, String field, String source, String value, Integer expectedVersion) {}
}
