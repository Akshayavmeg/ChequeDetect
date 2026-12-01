package com.massmutual.cheque.validation;

import static com.massmutual.cheque.validation.RuleAsserts.check;
import static com.massmutual.cheque.validation.RuleAsserts.inconclusive;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 5.3: issue date vs business date under a configurable, still-unconfirmed development policy. */
class ChequeDateRuleTest {
    private static final String POLICY = "DATE_POLICY_UNCONFIRMED";

    private RuleResult run(Fx.Case c) { return Fx.run(c).get(RuleId.CHEQUE_DATE); }

    private Fx.Case on(String issue) { return new Fx.Case().confirm(ConfirmField.CHEQUE_DATE, issue); }

    @Test
    void issuedTodayPasses_butReviewStaysOnWhileThePolicyIsAnAssumption() {
        RuleResult r = run(on("2026-11-28"));
        check(r, Outcome.PASS, Severity.INFO, true, POLICY);
        assertThat(r.policy()).isEqualTo(new PolicyInfo("IN-DEFAULT-3M", "DEVELOPMENT_ASSUMPTION"));
        assertThat(r.evidence()).extracting(Evidence::source).containsExactly(EvidenceSource.OPERATOR_CONFIRMED, EvidenceSource.SYSTEM_CLOCK_CONFIG);
    }

    @Test
    void futureDatedFailsAsWarning() {
        check(run(on("2026-11-29")), Outcome.FAIL, Severity.WARNING, true, "CHEQUE_FUTURE_DATED", POLICY);
    }

    @Test
    void toleranceDaysComeFromConfiguration() {
        Fx.Case c = on("2026-11-29");
        c.props = new ValidationProperties("Asia/Kolkata", new ValidationProperties.DatePolicy("X", "IN", 3, false, 1), Fx.props().policyConfirmed(), 0.9, 0.92, 0.75);
        check(run(c), Outcome.PASS, Severity.INFO, true, POLICY);
    }

    @Test
    void validityBoundaryIsInclusiveOnTheLastDay() {
        check(run(on("2026-08-28")), Outcome.PASS, Severity.INFO, true, POLICY); // 28 Aug + 3 months = 28 Nov
        check(run(on("2026-08-27")), Outcome.FAIL, Severity.WARNING, true, "CHEQUE_EXPIRED", POLICY);
    }

    @Test
    void monthEndAndLeapDayArithmetic() {
        check(run(on("2026-08-31")), Outcome.PASS, Severity.INFO, true, POLICY); // 31 Aug + 3 months = 30 Nov
        Fx.Case leapOk = on("2024-02-29");
        leapOk.today = LocalDate.of(2024, 5, 29);
        check(run(leapOk), Outcome.PASS, Severity.INFO, true, POLICY);
        Fx.Case leapLate = on("2024-02-29");
        leapLate.today = LocalDate.of(2024, 5, 30);
        check(run(leapLate), Outcome.FAIL, Severity.WARNING, true, "CHEQUE_EXPIRED", POLICY);
    }

    @Test
    void policyIsConfigurationNotCode() {
        Fx.Case c = on("2026-10-20");
        check(run(c), Outcome.PASS, Severity.INFO, true, POLICY);
        c.props = new ValidationProperties("Asia/Kolkata", new ValidationProperties.DatePolicy("IN-1M", "IN", 1, false, 0), Fx.props().policyConfirmed(), 0.9, 0.92, 0.75);
        check(run(c), Outcome.FAIL, Severity.WARNING, true, "CHEQUE_EXPIRED", POLICY); // only the configuration changed
    }

    @Test
    void futureDatedAllowedByPolicyIsNotAFailure() {
        Fx.Case c = on("2026-12-15");
        c.props = new ValidationProperties("Asia/Kolkata", new ValidationProperties.DatePolicy("X", "IN", 3, true, 0), Fx.props().policyConfirmed(), 0.9, 0.92, 0.75);
        check(run(c), Outcome.PASS, Severity.INFO, true, POLICY);
    }

    @Test
    void unconfirmedOrUnreadableDateIsInconclusiveNeverFail_theOcrDateIsOnlyASuggestion() {
        RuleResult r = run(new Fx.Case()); // OCR has a date, the operator has not confirmed it
        inconclusive(r, "CHEQUE_DATE_NOT_CONFIRMED", POLICY);
        assertThat(r.detail()).containsEntry("ocrDateAvailable", true);
        assertThat(r.evidence().get(0).source()).isEqualTo(EvidenceSource.OCR_UNVERIFIED);

        Fx.Case none = new Fx.Case().ocr(Fx.goodOcr().date(null, null));
        assertThat(run(none).detail()).containsEntry("ocrDateAvailable", false);

        inconclusive(run(new Fx.Case().unreadable(ConfirmField.CHEQUE_DATE)), "CHEQUE_DATE_MARKED_UNREADABLE", POLICY);
    }

    @Test
    void anExpiredOcrDateAloneNeverFails() { // unconfirmed expired reading
        assertThat(run(new Fx.Case().ocr(Fx.goodOcr().date("2020-01-01", 0.99))).outcome()).isEqualTo(Outcome.INCONCLUSIVE);
    }

    @Test
    void criticalOnlyInATestOnlyConfigurationWithTheConfirmedPolicy() {
        Fx.Case c = on("2026-01-01");
        RuleResult shipped = run(c);
        assertThat(shipped.severity()).isEqualTo(Severity.WARNING);

        c.props = Fx.props(RuleId.CHEQUE_DATE); // TEST-ONLY override: policy confirmed by (pretend) MassMutual
        RuleResult r = run(c);
        check(r, Outcome.FAIL, Severity.CRITICAL, true, "CHEQUE_EXPIRED");
        assertThat(r.policy().status()).isEqualTo("CONFIRMED");
    }

    @Test
    void businessDateUsesTheConfiguredZone() {
        Clock c = new ValidationConfig().validationClock(Fx.props());
        assertThat(c.getZone()).isEqualTo(ZoneId.of("Asia/Kolkata"));
        // 20:00 UTC on 27 Nov is already 28 Nov in India: the business date must follow the configured zone
        assertThat(LocalDate.now(Clock.fixed(Instant.parse("2026-11-27T20:00:00Z"), c.getZone()))).isEqualTo(LocalDate.of(2026, 11, 28));
    }

    @Test
    void noPolicyDefaultsLiveInTheRule() { // the rule must work for any configured policy; sanity check with a 12-month policy
        Fx.Case c = on("2026-01-15");
        c.props = new ValidationProperties("Asia/Kolkata", new ValidationProperties.DatePolicy("IN-12M", "IN", 12, false, 0), Map.of(), 0.9, 0.92, 0.75);
        check(run(c), Outcome.PASS, Severity.INFO, true, POLICY);
    }
}
