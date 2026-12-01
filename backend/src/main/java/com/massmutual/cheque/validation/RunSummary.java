package com.massmutual.cheque.validation;

import java.util.List;

/**
 * Descriptive aggregates computed AFTER all rules finish. They are never fed back into a rule and every rule's
 * individual result is kept exactly as produced. Not a decision.
 */
public record RunSummary(String overall, boolean criticalFailure, boolean manualReviewRequired) {

    public static RunSummary of(List<RuleResult> results) {
        boolean critical = results.stream().anyMatch(r -> r.outcome() == Outcome.FAIL && r.severity() == Severity.CRITICAL);
        boolean review = results.stream().anyMatch(RuleResult::manualReview);
        boolean anyCode = results.stream().anyMatch(r -> !r.codes().isEmpty());
        String overall = critical ? "HAS_CRITICAL_FAILURE" : review ? "NEEDS_REVIEW" : anyCode ? "PASSED_WITH_WARNINGS" : "ALL_PASSED";
        return new RunSummary(overall, critical, review);
    }
}
