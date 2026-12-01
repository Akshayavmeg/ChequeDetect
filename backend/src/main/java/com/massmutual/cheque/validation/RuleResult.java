package com.massmutual.cheque.validation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Result of ONE rule. Immutable. Rules produce it; EvidenceGuard may rewrite it (never touching other rules);
 * the run summary only reads it.
 */
public record RuleResult(
        RuleId rule,
        Outcome outcome,
        Severity severity,
        List<String> codes,
        boolean manualReview,
        List<Evidence> evidence,
        PolicyInfo policy,
        List<Reference> references,
        Map<String, Object> detail) {

    public RuleResult {
        codes = List.copyOf(codes);
        evidence = List.copyOf(evidence);
        references = List.copyOf(references);
        detail = Map.copyOf(detail);
    }

    private static RuleResult make(RuleId r, Outcome o, Severity s, List<String> codes, List<Evidence> ev, List<Reference> refs, Map<String, Object> detail) {
        boolean review = o == Outcome.FAIL || o == Outcome.INCONCLUSIVE || o == Outcome.ERROR; // P5
        return new RuleResult(r, o, s, codes, review, ev, null, refs, detail);
    }

    public static RuleResult pass(RuleId r, List<String> codes, List<Evidence> ev, Map<String, Object> detail) {
        return make(r, Outcome.PASS, Severity.INFO, codes, ev, List.of(), detail);
    }

    public static RuleResult fail(RuleId r, Severity sev, List<String> codes, List<Evidence> ev, List<Reference> refs, Map<String, Object> detail) {
        return make(r, Outcome.FAIL, sev, codes, ev, refs, detail);
    }

    public static RuleResult inconclusive(RuleId r, List<String> codes, List<Evidence> ev, Map<String, Object> detail) {
        return make(r, Outcome.INCONCLUSIVE, Severity.INFO, codes, ev, List.of(), detail);
    }

    public static RuleResult notApplicable(RuleId r, List<String> codes, List<Evidence> ev) {
        return make(r, Outcome.NOT_APPLICABLE, Severity.INFO, codes, ev, List.of(), Map.of());
    }

    public static RuleResult error(RuleId r) {
        return make(r, Outcome.ERROR, Severity.INFO, List.of("RULE_ERROR"), List.of(), List.of(), Map.of());
    }

    public RuleResult withPolicy(PolicyInfo p) { return new RuleResult(rule, outcome, severity, codes, manualReview, evidence, p, references, detail); }
    public RuleResult withManualReview(boolean m) { return new RuleResult(rule, outcome, severity, codes, m, evidence, policy, references, detail); }

    public RuleResult withCode(String c) {
        List<String> l = new ArrayList<>(codes);
        if (!l.contains(c)) l.add(c);
        return new RuleResult(rule, outcome, severity, l, manualReview, evidence, policy, references, detail);
    }
}
