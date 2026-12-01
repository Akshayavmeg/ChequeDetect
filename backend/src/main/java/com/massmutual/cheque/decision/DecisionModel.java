package com.massmutual.cheque.decision;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * M8 vocabulary (design docs/M8-RISK-DECISION-DESIGN.md). Plain data only, so the engine stays pure and testable with in-memory values.
 * Deliberately absent everywhere: any numeric score, probability, weight, OCR confidence or cheque value.
 */
public final class DecisionModel {
    private DecisionModel() {}

    /**
     * A recommendation for a person, never an action (B-1). APPROVE means only "No concern identified under the configured checks" (B-2); it never asserts that a cheque has been verified.
     * REJECT stays in the vocabulary for compatibility but NO rule or evidence can produce it in this release (B-3, B-5): the engine never returns it.
     */
    public enum Recommendation { APPROVE, MANUAL_REVIEW, REJECT }

    /** A label for routing and display, derived by rules, never from a computed number. There is deliberately no "LOW_RISK" or "SAFE". */
    public enum RiskCategory { BLOCKED, HIGH_CONCERN, ELEVATED_CONCERN, NOT_ASSESSABLE, NO_CONCERN_IDENTIFIED }

    public enum ReasonCategory { HARD_GATE, VERIFIED_FACT, INDICATOR, COVERAGE, DATA_QUALITY, POLICY, INPUT }

    public enum Effect { FORCES_REVIEW, RAISES_PRIORITY, INFORMATIONAL, BLOCKS_APPROVAL }

    /** State of one upstream evidence source (M5 run or M6/M7 run), separate from the recommendation. */
    public enum SourceState { COMPLETE, MISSING, RUNNING, FAILED, STALE, ERROR, UNRECOGNISED }

    /** One explainable reason. {@code codes} and {@code refs} are copied from the M5/M6/M7 rows that produced it; {@code textKey} selects fixed wording. */
    public record Reason(String code, ReasonCategory category, Effect effect, String source, List<String> refs, List<String> codes, String textKey) {
        static Reason of(String code, ReasonCategory c, Effect e, String source, List<String> refs, List<String> codes) {
            return new Reason(code, c, e, source, refs == null ? List.of() : List.copyOf(refs), codes == null ? List.of() : List.copyOf(codes), "decision.reason." + code.toLowerCase());
        }
    }

    // ---- engine input: a read-only snapshot of stored M5, M6 and M7 results ---------------------------------------------------------------------
    public record Rule(String rule, String outcome, String severity, boolean manualReview, List<String> codes) {}

    public record M5(UUID runId, String status, String overall, boolean criticalFailure, boolean manualReviewRequired, OffsetDateTime ocrProcessedAt,
            OffsetDateTime completedAt, String bankingSource, List<Rule> rules) {}

    public record FraudModuleRow(String module, String status, String reasonCode) {}

    public record Finding(String module, String tier, String code, String strength) {}

    public record Fraud(UUID runId, String status, String errorCode, String reviewPriority, UUID m5RunId, OffsetDateTime ocrProcessedAt, List<FraudModuleRow> modules, List<Finding> findings) {}

    /**
     * @param currentOcrProcessedAt   when the OCR the cheque currently has was produced (null: unknown)
     * @param currentM5RunId          the latest COMPLETED M5 run now (null: none)
     * @param confirmations           field -> status of the CURRENT operator confirmation (absent field = unconfirmed)
     * @param latestConfirmationAt    when the newest confirmation was made (null: none)
     */
    public record Inputs(OffsetDateTime currentOcrProcessedAt, UUID currentM5RunId, M5 m5, Map<String, String> confirmations, OffsetDateTime latestConfirmationAt, Fraud fraud) {}

    /** Business policy (approved defaults B-1..B-5, 2026-11-30). A fraud module is required for APPROVE only if listed here; the approved default lists none (B-4). */
    public record Policy(String version, boolean approvalPolicyConfirmed, List<String> requiredConfirmations, Set<String> requiredFraudModules) {}

    public record ModuleState(String module, String status, String reasonCode) {}

    /** What the evidence looked like, kept apart from the recommendation. */
    public record EvidenceStatus(SourceState m5, UUID m5RunId, String m5Overall, SourceState fraud, UUID fraudRunId, String reviewPriority, boolean coverageComplete,
            List<String> coverageGaps, List<ModuleState> modules) {}

    public record Result(Recommendation recommendation, RiskCategory riskCategory, String decidingGate, List<Reason> reasons, EvidenceStatus evidence, List<String> limitations) {}
}
