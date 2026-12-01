package com.massmutual.cheque.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * One validation run. Descriptive only: there is no decision, approval, risk or fraud field. status NOT_RUN = never validated.
 */
public record ValidationRunResponse(
        UUID chequeId,
        Integer runNumber,
        String status,
        Boolean stale,
        String overall,
        Boolean criticalFailure,
        Boolean manualReviewRequired,
        String bankingSource,
        OffsetDateTime ocrProcessedAt,
        String rulesVersion,
        List<RuleResultDto> results) {

    public record RuleResultDto(String rule, String outcome, String severity, boolean manualReview, JsonNode codes, JsonNode evidence,
            JsonNode policy, JsonNode references, JsonNode detail) {}

    public static ValidationRunResponse notRun(UUID chequeId) {
        return new ValidationRunResponse(chequeId, null, "NOT_RUN", null, null, null, null, null, null, null, List.of());
    }
}
