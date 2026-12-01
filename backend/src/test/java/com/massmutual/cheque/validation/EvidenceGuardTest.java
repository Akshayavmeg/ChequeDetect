package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The guard rewrites a violating result of ONE rule and nothing else; correct results pass through untouched. */
class EvidenceGuardTest {
    private final EvidenceGuard guard = new EvidenceGuard();
    private final ValidationContext ctx = new Fx.Case().ctx();

    private static RuleResult raw(RuleId r, Outcome o, Severity s, boolean review, List<Evidence> ev) {
        return new RuleResult(r, o, s, List.of("X"), review, ev, null, List.of(), Map.of());
    }

    @Test
    void aPassBuiltOnAnUnverifiedOcrInputBecomesInconclusive() {
        RuleResult r = guard.check(raw(RuleId.CHEQUE_DATE, Outcome.PASS, Severity.INFO, false, List.of(Evidence.in("chequeDate", EvidenceSource.OCR_UNVERIFIED))), ctx);
        assertThat(r.outcome()).isEqualTo(Outcome.INCONCLUSIVE);
        assertThat(r.manualReview()).isTrue();
        assertThat(r.codes()).contains(EvidenceGuard.DOWNGRADED);
    }

    @Test
    void aFailBuiltOnAFlaggedOrProxyOrMissingInputBecomesInconclusive() {
        Evidence ref = Evidence.ref("accountRecord", EvidenceSource.AUTHORITATIVE_DATA);
        for (Evidence bad : List.of(
                Evidence.in("chequeNumber", EvidenceSource.OCR_EVALUATED_RULE).flagged(true),
                Evidence.in("bankName", EvidenceSource.OCR_PROXY),
                Evidence.in("chequeDate", EvidenceSource.NOT_AVAILABLE))) {
            RuleResult r = guard.check(raw(RuleId.CHEQUE_SERIES, Outcome.FAIL, Severity.WARNING, true, List.of(bad, ref)), ctx);
            assertThat(r.outcome()).as(bad.source().name()).isEqualTo(Outcome.INCONCLUSIVE);
            assertThat(r.references()).isEmpty();
        }
    }

    @Test
    void aFailWithoutATrustedNonOcrReferenceBecomesInconclusive() {
        RuleResult noRef = guard.check(raw(RuleId.CHEQUE_DATE, Outcome.FAIL, Severity.WARNING, true, List.of(Evidence.in("chequeDate", EvidenceSource.OPERATOR_CONFIRMED))), ctx);
        assertThat(noRef.outcome()).isEqualTo(Outcome.INCONCLUSIVE);
        RuleResult ocrRef = guard.check(raw(RuleId.CHEQUE_DATE, Outcome.FAIL, Severity.WARNING, true,
                List.of(Evidence.in("chequeDate", EvidenceSource.OPERATOR_CONFIRMED), Evidence.ref("x", EvidenceSource.OCR_EVALUATED_RULE))), ctx);
        assertThat(ocrRef.outcome()).isEqualTo(Outcome.INCONCLUSIVE);
    }

    @Test
    void criticalIsCappedToWarningUnlessThePolicyIsConfirmed() {
        List<Evidence> ev = List.of(Evidence.in("chequeDate", EvidenceSource.OPERATOR_CONFIRMED), Evidence.ref("datePolicy", EvidenceSource.SYSTEM_CLOCK_CONFIG));
        RuleResult capped = guard.check(raw(RuleId.CHEQUE_DATE, Outcome.FAIL, Severity.CRITICAL, true, ev), ctx);
        assertThat(capped.severity()).isEqualTo(Severity.WARNING);
        assertThat(capped.outcome()).isEqualTo(Outcome.FAIL); // capped, not suppressed
        ValidationContext confirmed = new Fx.Case().ctx().toBuilder().props(Fx.props(RuleId.CHEQUE_DATE)).build(); // TEST-ONLY
        RuleResult kept = guard.check(raw(RuleId.CHEQUE_DATE, Outcome.FAIL, Severity.CRITICAL, true, ev), confirmed);
        assertThat(kept.severity()).isEqualTo(Severity.CRITICAL);
        assertThat(kept.codes()).doesNotContain(EvidenceGuard.DOWNGRADED);
    }

    @Test
    void payeeAndIfscCanNeverBeCritical() {
        ValidationContext all = new Fx.Case().ctx().toBuilder().props(Fx.props(RuleId.values())).build();
        for (RuleId id : List.of(RuleId.PAYEE_MATCH, RuleId.IFSC_BANK)) {
            RuleResult r = guard.check(raw(id, Outcome.FAIL, Severity.CRITICAL, true,
                    List.of(Evidence.in("x", EvidenceSource.OPERATOR_CONFIRMED), Evidence.ref("y", EvidenceSource.OPERATOR_PROVIDED))), all);
            assertThat(r.severity()).isEqualTo(Severity.WARNING);
        }
    }

    @Test
    void severityAndManualReviewLadders() {
        List<Evidence> ev = List.of(Evidence.in("a", EvidenceSource.OPERATOR_CONFIRMED), Evidence.ref("b", EvidenceSource.AUTHORITATIVE_DATA));
        assertThat(guard.check(raw(RuleId.ACCOUNT_STATUS, Outcome.FAIL, Severity.INFO, true, ev), ctx).severity()).isEqualTo(Severity.WARNING);
        assertThat(guard.check(raw(RuleId.ACCOUNT_STATUS, Outcome.PASS, Severity.WARNING, false, ev), ctx).severity()).isEqualTo(Severity.INFO);
        assertThat(guard.check(raw(RuleId.ACCOUNT_STATUS, Outcome.FAIL, Severity.WARNING, false, ev), ctx).manualReview()).isTrue();
        assertThat(guard.check(raw(RuleId.ACCOUNT_STATUS, Outcome.INCONCLUSIVE, Severity.INFO, false, ev), ctx).manualReview()).isTrue();
        assertThat(guard.check(raw(RuleId.ACCOUNT_STATUS, Outcome.PASS, Severity.INFO, false, List.of(Evidence.in("n", EvidenceSource.OCR_EVALUATED_RULE).flagged(true))), ctx).manualReview()).isTrue();
    }

    @Test
    void aCorrectResultPassesThroughUnchanged_andInformationalEvidenceIsExempt() {
        RuleResult ok = raw(RuleId.IFSC_BANK, Outcome.PASS, Severity.INFO, false,
                List.of(Evidence.in("ifsc", EvidenceSource.OCR_EVALUATED_RULE), Evidence.info("bankName", EvidenceSource.OCR_PROXY)));
        assertThat(guard.check(ok, ctx)).isEqualTo(ok);
    }
}
