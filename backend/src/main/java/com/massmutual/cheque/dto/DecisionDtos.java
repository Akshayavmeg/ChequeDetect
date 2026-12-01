package com.massmutual.cheque.dto;

import java.time.OffsetDateTime;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * M8 API shapes: a recommendation for a person, the evidence status kept apart from it, and fixed-code reasons. No probability, score, weight or
 * OCR-confidence field exists anywhere in these types (a guard test enforces it).
 */
public final class DecisionDtos {
    private DecisionDtos() {}

    public static final String NOTICE = "A recommendation, not a decision. Indicators are not proof of fraud. A person must review the evidence.";

    public record DecisionView(UUID chequeId, Integer runNumber, String status, String recommendation, String riskCategory, String decidingGate, String decisionMode,
            String policyVersion, String engineVersion, JsonNode reasons, JsonNode evidenceStatus, JsonNode limitations, String errorCode, Boolean stale,
            OffsetDateTime completedAt, String notice) {
        public static DecisionView notRun(UUID chequeId) {
            return new DecisionView(chequeId, null, "NOT_RUN", null, null, null, null, null, null, null, null, null, null, null, null, NOTICE);
        }
    }

    /** What an OPERATOR may see: a neutral status only (same wording as the M6 referral). */
    public record ReferralView(UUID chequeId, String status) {}
}
