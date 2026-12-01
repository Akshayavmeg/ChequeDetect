package com.massmutual.cheque.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Fraud-analysis API shapes. Descriptive evidence only: a review-priority label, tiered findings, what was not assessed and the context
 * (OCR confidence and M5 summary side by side, never merged). No probability, score, verdict, approve/reject field exists.
 */
public final class FraudDtos {
    private FraudDtos() {}

    public static final String NOTICE = "Indicators are not proof of fraud and are not a decision. A person must review the evidence.";

    public record ModuleView(String module, String status, String reasonCode, JsonNode limitations, JsonNode measurements, Integer durationMs, String version) {}

    public record FindingView(String module, String tier, String code, String strength, JsonNode evidence, JsonNode regions, JsonNode references, JsonNode detail) {}

    public record RunView(UUID chequeId, Integer runNumber, String status, String errorCode, String reviewPriority, JsonNode priorityContributions,
            List<ModuleView> modules, List<FindingView> findings, JsonNode modulesNotAssessed, JsonNode context, Boolean stale,
            OffsetDateTime startedAt, OffsetDateTime completedAt, String notice) {
        public static RunView notRun(UUID chequeId) {
            return new RunView(chequeId, null, "NOT_RUN", null, null, null, List.of(), List.of(), null, null, null, null, null, NOTICE);
        }
    }

    /** What an OPERATOR may see: a neutral status, nothing about indicators, modules or reasons. */
    public record ReferralView(UUID chequeId, String status) {}
}
