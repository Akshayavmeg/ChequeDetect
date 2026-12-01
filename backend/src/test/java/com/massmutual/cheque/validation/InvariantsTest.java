package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/** Invariants over all six rules: missing/unverified input never FAILs; aggregation never alters a rule; no decision wording. */
class InvariantsTest {

    private static void assertNoFailAndNoGuard(Fx.Case c) {
        Fx.run(c).forEach((id, r) -> {
            assertThat(r.outcome()).as("%s must not FAIL on missing or unverified input", id).isNotEqualTo(Outcome.FAIL);
            assertThat(r.codes()).as("%s needed no guard rewrite", id).doesNotContain(EvidenceGuard.DOWNGRADED);
            if (r.outcome() == Outcome.INCONCLUSIVE || r.outcome() == Outcome.ERROR) assertThat(r.manualReview()).as("%s review", id).isTrue();
        });
    }

    @TestFactory
    List<DynamicTest> missingOrUnverifiedOcrInputNeverProducesAFail() {
        Map<String, Consumer<Fx.Case>> variants = new java.util.LinkedHashMap<>();
        variants.put("empty OCR, nothing confirmed", c -> c.ocr(new Fx.Ocr()));
        variants.put("good OCR, nothing confirmed", c -> { });
        variants.put("cheque number low confidence", c -> c.ocr.number("100001", 0.40));
        variants.put("cheque number absent", c -> c.ocr.number(null, null));
        variants.put("IFSC low confidence", c -> c.ocr.ifsc("ICIC0MOCK01", 0.40));
        variants.put("IFSC absent", c -> c.ocr.ifsc(null, null));
        variants.put("Canara layout", c -> c.ocr.bank("CANARA BANK"));
        variants.put("unverified account/payee/date OCR values, expired and mismatching", c ->
                c.ocr.account(Fx.ACC_CLOSED, 0.99).payee("Zed Quark", 0.99).date("2020-01-01", 0.99));
        variants.put("operator marked everything unreadable", c -> {
            c.unreadable(ConfirmField.ACCOUNT_NUMBER);
            c.unreadable(ConfirmField.PAYEE_NAME);
            c.unreadable(ConfirmField.CHEQUE_DATE);
        });
        return variants.entrySet().stream().map(e -> DynamicTest.dynamicTest(e.getKey(), () -> {
            Fx.Case c = new Fx.Case().correct(ConfirmField.EXPECTED_PAYEE, "Rahul Sharma"); // an expected payee exists, nothing else is confirmed
            e.getValue().accept(c);
            assertNoFailAndNoGuard(c);
        })).toList();
    }

    @Test
    void aggregationIsDescriptiveAndNeverAltersARuleResult() {
        Fx.Case c = new Fx.Case().confirmAll();
        c.dups.sameSha.add(java.util.UUID.randomUUID());
        ValidationContext ctx = c.ctx();
        ValidationEngine engine = Fx.engine();
        List<RuleResult> fromEngine = engine.evaluate(ctx);
        EvidenceGuard guard = new EvidenceGuard();
        for (ValidationRule rule : engine.rules()) { // each result equals what the rule (plus its own guard) produces in isolation
            RuleResult alone = guard.check(rule.evaluate(ctx), ctx);
            assertThat(fromEngine.stream().filter(r -> r.rule() == rule.id()).findFirst().orElseThrow()).isEqualTo(alone);
        }
        List<RuleResult> copy = List.copyOf(fromEngine);
        RunSummary.of(fromEngine);
        assertThat(fromEngine).isEqualTo(copy); // computing the summary changes nothing
    }

    @Test
    void summaryDefinitions() {
        RuleResult pass = RuleResult.pass(RuleId.ACCOUNT_STATUS, List.of(), List.of(Evidence.in("a", EvidenceSource.OPERATOR_CONFIRMED)), Map.of());
        RuleResult passCode = RuleResult.pass(RuleId.IFSC_BANK, List.of("BANK_NAME_NOT_CORROBORATED"), List.of(Evidence.in("a", EvidenceSource.OPERATOR_CONFIRMED)), Map.of());
        RuleResult review = RuleResult.inconclusive(RuleId.CHEQUE_DATE, List.of("X"), List.of(), Map.of());
        RuleResult warn = RuleResult.fail(RuleId.DUPLICATE, Severity.WARNING, List.of("Y"), List.of(), List.of(), Map.of());
        RuleResult crit = RuleResult.fail(RuleId.DUPLICATE, Severity.CRITICAL, List.of("Y"), List.of(), List.of(), Map.of());
        assertThat(RunSummary.of(List.of(pass)).overall()).isEqualTo("ALL_PASSED");
        assertThat(RunSummary.of(List.of(pass, passCode)).overall()).isEqualTo("PASSED_WITH_WARNINGS");
        assertThat(RunSummary.of(List.of(pass, review)).overall()).isEqualTo("NEEDS_REVIEW");
        RunSummary w = RunSummary.of(List.of(pass, warn));
        assertThat(w.overall()).isEqualTo("NEEDS_REVIEW");
        assertThat(w.criticalFailure()).isFalse(); // an ordinary FAIL is not critical
        assertThat(RunSummary.of(List.of(pass, crit)).overall()).isEqualTo("HAS_CRITICAL_FAILURE");
    }

    @Test
    void noRuleResultOrCodeUsesDecisionOrFraudWording() {
        Fx.Case c = new Fx.Case().confirmAll();
        Fx.run(c).values().forEach(r -> {
            String text = (r.codes() + " " + r.detail().keySet() + " " + r.evidence()).toLowerCase();
            assertThat(text).doesNotContain("approve", "reject", "fraud", "decision", "risk");
        });
        for (java.lang.reflect.RecordComponent rc : RuleResult.class.getRecordComponents()) {
            assertThat(rc.getName().toLowerCase()).doesNotContain("decision", "approv", "reject", "fraud", "risk");
        }
    }

    @Test
    void ocrConfidenceNeverChangesAnOutcomeExceptThroughTheReliabilityFlag() {
        // payee/date/account confidences are unverified inputs: varying them must not change any rule's outcome
        Fx.Case low = new Fx.Case().confirmAll().ocr(Fx.goodOcr().payee("Test Payee Alpha", 0.01).account(Fx.ACC_OK, 0.01).date("2026-11-20", 0.01));
        Fx.Case high = new Fx.Case().confirmAll().ocr(Fx.goodOcr().payee("Test Payee Alpha", 0.99).account(Fx.ACC_OK, 0.99).date("2026-11-20", 0.99));
        Map<RuleId, RuleResult> l = Fx.run(low), h = Fx.run(high);
        for (RuleId id : RuleId.values()) assertThat(l.get(id).outcome()).as(id.name()).isEqualTo(h.get(id).outcome());
    }
}
