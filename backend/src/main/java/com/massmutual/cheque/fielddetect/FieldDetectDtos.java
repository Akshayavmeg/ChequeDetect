package com.massmutual.cheque.fielddetect;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public final class FieldDetectDtos {
    private FieldDetectDtos() {}

    public record Status(boolean enabled, List<String> classes, String note) {}

    /** state: DETECTED | NOT_DETECTED_NEEDS_REVIEW | FIELD_ABSENT_CONFIRMED. NOT_DETECTED_NEEDS_REVIEW is NOT proof of absence. */
    public record ClassState(String fieldClass, String state, int detections, Double bestScore, String absenceConfirmedBy, OffsetDateTime absenceConfirmedAt, String absenceNote, boolean conflict) {}

    /** status: DISABLED | NOT_RUN | COMPLETED | FAILED. */
    public record RunView(UUID chequeId, String status, UUID runId, OffsetDateTime completedAt, String errorCode, JsonNode result, List<ClassState> states, String notice) {}

    public record AbsenceRequest(String field, String note) {}
}
