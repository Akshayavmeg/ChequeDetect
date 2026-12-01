package com.massmutual.cheque.decision;

import com.massmutual.cheque.decision.DecisionModel.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * The M8 decision engine: a PURE, deterministic function from a snapshot of stored M5/M6/M7 results and a policy to a recommendation (no database, clock,
 * randomness, OCR confidence or cheque values; nothing is computed numerically). Gates, in order (design section 6):
 * G0 missing/stale/errored evidence, G1 confirmed critical rule failure, G2 verified facts, G3 indicators (via the M6 band), G4 coverage, G5 approval.
 * Approved defaults (2026-11-30): recommendation only (B-1); APPROVE = "No concern identified under the configured checks" (B-2); every critical rule failure routes to
 * MANUAL_REVIEW and the engine never returns REJECT (B-3, B-5); APPROVE requires fresh validation and all four operator confirmations, while a completed fraud module is NOT
 * mandatory (B-4). Missing, stale, errored or inconclusive evidence can only move a cheque toward MANUAL_REVIEW, never toward APPROVE.
 * Refinement of the design (fail-safe only): the hard gate G1 is evaluated whenever the M5 evidence itself is usable, even if the fraud run is missing. A fraud RUN must still be
 * current and error-free (G0), but no fraud MODULE has to have completed unless the policy lists it as required.
 */
@Component
public class DecisionEngine {
    public static final String ENGINE_VERSION = "m8.engine.1";
    private static final Set<String> OUTCOMES = Set.of("PASS", "FAIL", "INCONCLUSIVE", "NOT_APPLICABLE", "ERROR");
    private static final Set<String> SEVERITIES = Set.of("INFO", "WARNING", "CRITICAL");
    private static final Set<String> MODULE_STATUSES = Set.of("COMPLETED", "INCONCLUSIVE", "NOT_ASSESSED", "ERROR");
    private static final Set<String> TIERS = Set.of("VERIFIED_FINDING", "SUSPICIOUS_INDICATOR", "INCONCLUSIVE");
    private static final Set<String> STRENGTHS = Set.of("WEAK", "MODERATE", "STRONG");
    private static final Set<String> BANDS = Set.of("NONE_RAISED", "ELEVATED", "HIGH");
    private static final Set<String> CONFIRMED = Set.of("CONFIRMED_AS_READ", "CORRECTED");

    public Result decide(Inputs in, Policy policy) {
        List<Reason> reasons = new ArrayList<>();
        List<String> gaps = new ArrayList<>();
        SourceState m5State = m5State(in, reasons);
        SourceState fraudState = fraudState(in, reasons);
        List<String> limitations = new ArrayList<>(List.of("RECOMMENDATION_ONLY", "INDICATORS_ARE_NOT_PROOF_OF_FRAUD"));
        if (in.m5() != null && "mock".equalsIgnoreCase(in.m5().bankingSource())) limitations.add("DEVELOPMENT_DATA");
        List<ModuleState> modules = in.fraud() == null || in.fraud().modules() == null ? List.of()
                : in.fraud().modules().stream().map(m -> new ModuleState(m.module(), m.status(), m.reasonCode())).toList();

        // G0 (M5 part): an unusable M5 run means nothing about the cheque's validation can be relied on.
        if (m5State != SourceState.COMPLETE) {
            return result(Recommendation.MANUAL_REVIEW, RiskCategory.NOT_ASSESSABLE, "G0", reasons, in, m5State, fraudState, gaps, modules, limitations);
        }
        // G1: a confirmed critical rule failure (possible only when MassMutual confirmed that rule's policy in M5). B-3: ACCOUNT_STATUS, CHEQUE_SERIES, CHEQUE_DATE and
        // DUPLICATE failures ALL route to MANUAL_REVIEW; no rule can recommend rejection.
        List<Rule> critical = in.m5().rules().stream().filter(r -> "FAIL".equals(r.outcome()) && "CRITICAL".equals(r.severity())).toList();
        if (in.m5().criticalFailure() || !critical.isEmpty()) {
            for (Rule r : critical) reasons.add(Reason.of("M5_CRITICAL_FAILURE", ReasonCategory.HARD_GATE, Effect.FORCES_REVIEW, "M5", List.of("m5.rule:" + r.rule()), r.codes()));
            if (critical.isEmpty()) reasons.add(Reason.of("M5_CRITICAL_FAILURE", ReasonCategory.HARD_GATE, Effect.FORCES_REVIEW, "M5", List.of("m5.run"), List.of()));
            return result(Recommendation.MANUAL_REVIEW, RiskCategory.BLOCKED, "G1", reasons, in, m5State, fraudState, gaps, modules, limitations);
        }
        // G0 (fraud part)
        if (fraudState != SourceState.COMPLETE) {
            return result(Recommendation.MANUAL_REVIEW, RiskCategory.NOT_ASSESSABLE, "G0", reasons, in, m5State, fraudState, gaps, modules, limitations);
        }

        boolean forcing = false, facts = false;
        RiskCategory concern = RiskCategory.NO_CONCERN_IDENTIFIED;
        // G2: verified facts
        for (Rule r : in.m5().rules()) {
            if ("FAIL".equals(r.outcome())) {
                reasons.add(Reason.of("M5_RULE_FAILED", ReasonCategory.VERIFIED_FACT, Effect.FORCES_REVIEW, "M5", List.of("m5.rule:" + r.rule()), r.codes()));
                facts = true;
            } else if (r.manualReview()) {
                reasons.add(Reason.of("M5_MANUAL_REVIEW_FLAGGED", ReasonCategory.VERIFIED_FACT, Effect.FORCES_REVIEW, "M5", List.of("m5.rule:" + r.rule()), r.codes()));
                facts = true;
            }
        }
        if (!facts && in.m5().manualReviewRequired()) {
            reasons.add(Reason.of("M5_MANUAL_REVIEW_FLAGGED", ReasonCategory.VERIFIED_FACT, Effect.FORCES_REVIEW, "M5", List.of("m5.run"), List.of()));
            facts = true;
        }
        List<Finding> verified = in.fraud().findings().stream().filter(f -> "VERIFIED_FINDING".equals(f.tier())).toList();
        for (Finding f : verified) {
            reasons.add(Reason.of("M6_VERIFIED_FINDING", ReasonCategory.VERIFIED_FACT, Effect.FORCES_REVIEW, "M6", List.of(ref(f)), List.of(f.code())));
            facts = true;
        }
        // G3: indicators, only through the existing M6 band; a lone weak indicator never changes the recommendation.
        List<Finding> moderatePlus = new ArrayList<>();
        List<String> inconclusive = new ArrayList<>();   // inconclusive evidence is never a basis for approval
        for (Finding f : in.fraud().findings()) {
            if ("SUSPICIOUS_INDICATOR".equals(f.tier())) {
                boolean weak = "WEAK".equals(f.strength());
                if (!weak) moderatePlus.add(f);
                reasons.add(Reason.of(weak ? "M6_INDICATOR_WEAK" : "M6_INDICATOR", ReasonCategory.INDICATOR, weak ? Effect.INFORMATIONAL : Effect.RAISES_PRIORITY, "M6", List.of(ref(f)), List.of(f.code())));
            } else if ("INCONCLUSIVE".equals(f.tier())) {
                reasons.add(Reason.of("M6_INCONCLUSIVE_FINDING", ReasonCategory.COVERAGE, Effect.BLOCKS_APPROVAL, "M6", List.of(ref(f)), List.of(f.code())));
                inconclusive.add("INCONCLUSIVE_FINDING:" + f.module() + "/" + f.code());
            }
        }
        String band = in.fraud().reviewPriority();
        boolean bandRaised = !"NONE_RAISED".equals(band);
        if (bandRaised) {
            reasons.add(Reason.of("HIGH".equals(band) ? "M6_PRIORITY_BAND_HIGH" : "M6_PRIORITY_BAND_ELEVATED", ReasonCategory.INDICATOR, Effect.FORCES_REVIEW, "M6", List.of("m6.run"), List.of(band)));
        }
        forcing = facts || bandRaised || !moderatePlus.isEmpty();   // a MODERATE+ indicator forces review even if the stored band disagrees (fail safe)
        if (forcing) concern = RiskCategory.ELEVATED_CONCERN;
        boolean independent = verified.stream().anyMatch(v -> moderatePlus.stream().anyMatch(i -> !Objects.equals(i.module(), v.module())));
        if ("HIGH".equals(band) || independent) concern = RiskCategory.HIGH_CONCERN;

        // G4: coverage (what has NOT been assessed), kept separate from what was found.
        for (String field : policy.requiredConfirmations()) {
            String st = in.confirmations() == null ? null : in.confirmations().get(field);
            if (st == null || !CONFIRMED.contains(st)) {
                reasons.add(Reason.of("CONFIRMATION_INCOMPLETE", ReasonCategory.DATA_QUALITY, Effect.BLOCKS_APPROVAL, "M5", List.of("confirmation:" + field), List.of(st == null ? "UNCONFIRMED" : st)));
                gaps.add("CONFIRMATION_INCOMPLETE:" + field);
            }
        }
        for (Rule r : in.m5().rules()) {
            if ("INCONCLUSIVE".equals(r.outcome())) {
                reasons.add(Reason.of("RULE_INCONCLUSIVE", ReasonCategory.COVERAGE, Effect.BLOCKS_APPROVAL, "M5", List.of("m5.rule:" + r.rule()), r.codes()));
                gaps.add("RULE_INCONCLUSIVE:" + r.rule());
            }
        }
        for (String required : policy.requiredFraudModules().stream().sorted().toList()) {
            ModuleState ms = modules.stream().filter(m -> m.module().equals(required)).findFirst().orElse(null);
            if (ms == null || !"COMPLETED".equals(ms.status())) {
                reasons.add(Reason.of("REQUIRED_MODULE_NOT_ASSESSED", ReasonCategory.COVERAGE, Effect.BLOCKS_APPROVAL, "M6", List.of("m6.module:" + required), List.of(ms == null ? "NOT_ASSESSED" : ms.status())));
                gaps.add("REQUIRED_MODULE_NOT_ASSESSED:" + required);
            }
        }
        for (ModuleState m : modules) {
            if (!"COMPLETED".equals(m.status()) && !policy.requiredFraudModules().contains(m.module())) {
                boolean notAssessed = "NOT_ASSESSED".equals(m.status());
                reasons.add(Reason.of(notAssessed ? "MODULE_NOT_ASSESSED" : "MODULE_INCONCLUSIVE", ReasonCategory.COVERAGE, notAssessed ? Effect.INFORMATIONAL : Effect.BLOCKS_APPROVAL, "M6",
                        List.of("m6.module:" + m.module()), m.reasonCode() == null ? List.of() : List.of(m.reasonCode())));
                if (!notAssessed) inconclusive.add("MODULE_INCONCLUSIVE:" + m.module());
            }
        }
        gaps.addAll(inconclusive);
        if (forcing) return result(Recommendation.MANUAL_REVIEW, concern, facts ? "G2" : "G3", reasons, in, m5State, fraudState, gaps, modules, limitations);
        if (!gaps.isEmpty()) return result(Recommendation.MANUAL_REVIEW, RiskCategory.NOT_ASSESSABLE, "G4", reasons, in, m5State, fraudState, gaps, modules, limitations);

        // G5: nothing raised and everything required was assessed.
        if (policy.approvalPolicyConfirmed()) return result(Recommendation.APPROVE, RiskCategory.NO_CONCERN_IDENTIFIED, "G5", reasons, in, m5State, fraudState, gaps, modules, limitations);
        reasons.add(Reason.of("APPROVAL_POLICY_NOT_CONFIRMED", ReasonCategory.POLICY, Effect.BLOCKS_APPROVAL, "POLICY", List.of("policy:" + policy.version()), List.of()));
        return result(Recommendation.MANUAL_REVIEW, RiskCategory.NO_CONCERN_IDENTIFIED, "G5", reasons, in, m5State, fraudState, gaps, modules, limitations);
    }

    private static String ref(Finding f) { return "m6.finding:" + f.module() + "/" + f.code(); }

    private SourceState m5State(Inputs in, List<Reason> reasons) {
        M5 m = in.m5();
        if (m == null) return gap(reasons, SourceState.MISSING, "M5_NOT_RUN", "M5", "m5.run", List.of());
        if ("FAILED".equals(m.status())) return gap(reasons, SourceState.FAILED, "M5_RUN_FAILED", "M5", "m5.run", List.of());
        if (!"COMPLETED".equals(m.status()) || m.rules() == null || m.rules().stream().anyMatch(r -> !OUTCOMES.contains(r.outcome()) || !SEVERITIES.contains(r.severity())))
            return gap(reasons, SourceState.UNRECOGNISED, "M5_INPUT_UNRECOGNISED", "M5", "m5.run", List.of());
        List<Rule> errored = m.rules().stream().filter(r -> "ERROR".equals(r.outcome())).toList();
        if (!errored.isEmpty()) {
            for (Rule r : errored) reasons.add(Reason.of("M5_RULE_ERROR", ReasonCategory.INPUT, Effect.FORCES_REVIEW, "M5", List.of("m5.rule:" + r.rule()), r.codes()));
            return SourceState.ERROR;
        }
        boolean stale = !Objects.equals(m.ocrProcessedAt(), in.currentOcrProcessedAt())
                || (in.latestConfirmationAt() != null && m.completedAt() != null && in.latestConfirmationAt().isAfter(m.completedAt()));
        return stale ? gap(reasons, SourceState.STALE, "M5_STALE_INPUT", "M5", "m5.run", List.of()) : SourceState.COMPLETE;
    }

    private SourceState fraudState(Inputs in, List<Reason> reasons) {
        Fraud f = in.fraud();
        if (f == null) return gap(reasons, SourceState.MISSING, "FRAUD_NOT_RUN", "M6", "m6.run", List.of());
        if ("RUNNING".equals(f.status())) return gap(reasons, SourceState.RUNNING, "FRAUD_RUN_IN_PROGRESS", "M6", "m6.run", List.of());
        if ("FAILED".equals(f.status())) return gap(reasons, SourceState.FAILED, "FRAUD_RUN_FAILED", "M6", "m6.run", f.errorCode() == null ? List.of() : List.of(f.errorCode()));
        if (!"COMPLETED".equals(f.status()) || f.reviewPriority() == null || !BANDS.contains(f.reviewPriority()) || f.modules() == null || f.findings() == null
                || f.modules().stream().anyMatch(m -> !MODULE_STATUSES.contains(m.status()))
                || f.findings().stream().anyMatch(x -> !TIERS.contains(x.tier()) || ("SUSPICIOUS_INDICATOR".equals(x.tier()) && !STRENGTHS.contains(x.strength()))))
            return gap(reasons, SourceState.UNRECOGNISED, "FRAUD_INPUT_UNRECOGNISED", "M6", "m6.run", List.of());
        List<FraudModuleRow> errored = f.modules().stream().filter(m -> "ERROR".equals(m.status())).toList();
        if (!errored.isEmpty()) {
            for (FraudModuleRow m : errored) reasons.add(Reason.of("FRAUD_MODULE_ERROR", ReasonCategory.INPUT, Effect.FORCES_REVIEW, "M6", List.of("m6.module:" + m.module()), m.reasonCode() == null ? List.of() : List.of(m.reasonCode())));
            return SourceState.ERROR;
        }
        boolean stale = !Objects.equals(f.ocrProcessedAt(), in.currentOcrProcessedAt()) || !Objects.equals(f.m5RunId(), in.currentM5RunId());
        return stale ? gap(reasons, SourceState.STALE, "FRAUD_STALE_INPUT", "M6", "m6.run", List.of()) : SourceState.COMPLETE;
    }

    private static SourceState gap(List<Reason> reasons, SourceState s, String code, String source, String ref, List<String> codes) {
        reasons.add(Reason.of(code, ReasonCategory.INPUT, Effect.FORCES_REVIEW, source, List.of(ref), codes));
        return s;
    }

    private static Result result(Recommendation rec, RiskCategory cat, String gate, List<Reason> reasons, Inputs in, SourceState m5, SourceState fraud, List<String> gaps, List<ModuleState> modules, List<String> limitations) {
        EvidenceStatus ev = new EvidenceStatus(m5, in.m5() == null ? null : in.m5().runId(), in.m5() == null ? null : in.m5().overall(), fraud,
                in.fraud() == null ? null : in.fraud().runId(), in.fraud() == null ? null : in.fraud().reviewPriority(), gaps.isEmpty() && m5 == SourceState.COMPLETE && fraud == SourceState.COMPLETE,
                List.copyOf(gaps), modules);
        return new Result(rec, cat, gate, List.copyOf(reasons), ev, List.copyOf(limitations));
    }
}
