package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

/** Assertion helper: outcome, severity, manual review and codes, and "the guard never had to rewrite a normal result". */
final class RuleAsserts {
    private RuleAsserts() {}

    static void check(RuleResult r, Outcome outcome, Severity severity, boolean review, String... codes) {
        assertThat(r.outcome()).as("%s outcome", r.rule()).isEqualTo(outcome);
        assertThat(r.severity()).as("%s severity", r.rule()).isEqualTo(severity);
        assertThat(r.manualReview()).as("%s manualReview", r.rule()).isEqualTo(review);
        assertThat(r.codes()).as("%s codes", r.rule()).containsExactlyInAnyOrderElementsOf(Arrays.asList(codes));
        assertThat(r.codes()).as("%s needed no guard rewrite", r.rule()).doesNotContain(EvidenceGuard.DOWNGRADED);
        assertThat(r.evidence()).as("%s evidence recorded", r.rule()).isNotEmpty().allSatisfy(e -> assertThat(e.source()).isNotNull());
    }

    /** NOT_APPLICABLE results carry no inputs, so they are exempt from "evidence not empty". */
    static void checkNa(RuleResult r, String... codes) {
        assertThat(r.outcome()).isEqualTo(Outcome.NOT_APPLICABLE);
        assertThat(r.severity()).isEqualTo(Severity.INFO);
        assertThat(r.manualReview()).isFalse();
        assertThat(r.codes()).containsExactlyInAnyOrderElementsOf(Arrays.asList(codes));
    }

    static void warnFail(RuleResult r, boolean review, String... codes) { check(r, Outcome.FAIL, Severity.WARNING, review, codes); }

    static void pass(RuleResult r, String... codes) { check(r, Outcome.PASS, Severity.INFO, false, codes); }

    static void inconclusive(RuleResult r, String... codes) { check(r, Outcome.INCONCLUSIVE, Severity.INFO, true, codes); }
}
