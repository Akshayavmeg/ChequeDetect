package com.massmutual.cheque.validation;

import static com.massmutual.cheque.validation.RuleAsserts.check;
import static com.massmutual.cheque.validation.RuleAsserts.inconclusive;
import static com.massmutual.cheque.validation.RuleAsserts.pass;
import static com.massmutual.cheque.validation.RuleAsserts.warnFail;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** S1-S12 from the approved design, section 11. Every scenario asserts every rule. */
class ScenariosTest {
    private static final UUID OTHER = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final String POLICY = "DATE_POLICY_UNCONFIRMED";

    private static Map<RuleId, RuleResult> run(Fx.Case c) { return Fx.run(c); }

    private static RunSummary summary(Map<RuleId, RuleResult> m) { return RunSummary.of(List.copyOf(m.values())); }

    /** Confirmed account/date, operator expected payee, OCR payee NOT confirmed. */
    private static Fx.Case payeeUnconfirmed() {
        return new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK).confirm(ConfirmField.CHEQUE_DATE, "2026-11-20")
                .correct(ConfirmField.EXPECTED_PAYEE, "Test Payee Alpha");
    }

    @Test
    void S1_unconfirmedPayeeAlongsideAConfirmedFileDuplicate() {
        Fx.Case c = payeeUnconfirmed();
        c.dups.sameSha.add(OTHER);
        Map<RuleId, RuleResult> r = run(c);
        inconclusive(r.get(RuleId.PAYEE_MATCH), "PAYEE_NOT_CONFIRMED");
        assertThat(r.get(RuleId.PAYEE_MATCH).detail()).containsKey("indicativeSimilarity");
        warnFail(r.get(RuleId.DUPLICATE), true, "DUPLICATE_FILE_SHA256");
        assertThat(r.get(RuleId.DUPLICATE).references()).containsExactly(new Reference("CHEQUE", OTHER.toString(), "FILE_SHA256"));
        pass(r.get(RuleId.ACCOUNT_STATUS));
        pass(r.get(RuleId.CHEQUE_SERIES));
        pass(r.get(RuleId.IFSC_BANK));
        check(r.get(RuleId.CHEQUE_DATE), Outcome.PASS, Severity.INFO, true, POLICY);
        RunSummary s = summary(r);
        assertThat(s.criticalFailure()).isFalse();
        assertThat(s.overall()).isEqualTo("NEEDS_REVIEW");
    }

    @Test
    void S2_unconfirmedPayeeWithAConfirmedChequeReferenceDuplicate() {
        Fx.Case c = payeeUnconfirmed();
        c.dups.refMatches.add(new DuplicateLookup.RunMatch(OTHER, true));
        Map<RuleId, RuleResult> r = run(c);
        inconclusive(r.get(RuleId.PAYEE_MATCH), "PAYEE_NOT_CONFIRMED");
        warnFail(r.get(RuleId.DUPLICATE), true, "DUPLICATE_CHEQUE_REFERENCE");
        assertThat(r.get(RuleId.DUPLICATE).references()).containsExactly(new Reference("CHEQUE", OTHER.toString(), "CHEQUE_REFERENCE"));
        pass(r.get(RuleId.ACCOUNT_STATUS)); // evaluated independently from provider data
        assertThat(summary(r).criticalFailure()).isFalse();
    }

    @Test
    void S3_unconfirmedAccountWithAConfirmedExpiredDate() {
        Fx.Case c = new Fx.Case().confirm(ConfirmField.CHEQUE_DATE, "2026-01-01");
        Map<RuleId, RuleResult> r = run(c);
        inconclusive(r.get(RuleId.ACCOUNT_STATUS), "ACCOUNT_NOT_CONFIRMED");
        inconclusive(r.get(RuleId.CHEQUE_SERIES), "ACCOUNT_NOT_CONFIRMED");
        inconclusive(r.get(RuleId.DUPLICATE), "ACCOUNT_NOT_CONFIRMED");
        check(r.get(RuleId.CHEQUE_DATE), Outcome.FAIL, Severity.WARNING, true, "CHEQUE_EXPIRED", POLICY);
        pass(r.get(RuleId.IFSC_BANK), "ACCOUNT_NOT_CONFIRMED"); // reference-only check still runs
        // (a) was still evaluated: the file-hash input is present on the duplicate result
        assertThat(r.get(RuleId.DUPLICATE).evidence()).anySatisfy(e -> {
            assertThat(e.input()).isEqualTo("fileSha256");
            assertThat(e.role()).isEqualTo(EvidenceRole.INPUT);
        });
    }

    @Test
    void S4_unconfirmedAccountWithAnExactFileDuplicate() {
        Fx.Case c = new Fx.Case();
        c.dups.sameSha.add(OTHER);
        RuleResult d = run(c).get(RuleId.DUPLICATE);
        warnFail(d, true, "DUPLICATE_FILE_SHA256", "ACCOUNT_NOT_CONFIRMED"); // (b)'s inconclusive code is recorded without removing the FAIL
        assertThat(d.references()).hasSize(1);
    }

    @Test
    void S5_flaggedNumberWithAConfirmedClosedAccount() {
        Fx.Case c = new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_CLOSED).confirm(ConfirmField.CHEQUE_DATE, "2026-11-20")
                .ocr(Fx.goodOcr().bank("CANARA BANK")); // Canara layout: cheque number flagged
        Map<RuleId, RuleResult> r = run(c);
        inconclusive(r.get(RuleId.CHEQUE_SERIES), "CHEQUE_NUMBER_LOW_RELIABILITY");
        inconclusive(r.get(RuleId.DUPLICATE), "CHEQUE_NUMBER_LOW_RELIABILITY");
        warnFail(r.get(RuleId.ACCOUNT_STATUS), true, "ACCOUNT_CLOSED");
        check(r.get(RuleId.CHEQUE_DATE), Outcome.PASS, Severity.INFO, true, POLICY);
        pass(r.get(RuleId.IFSC_BANK), "BANK_NAME_NOT_CORROBORATED"); // IFSC judged on its own inputs
    }

    @Test
    void S6_bankingOutageWithAnExpiredDateAndAFileDuplicate() {
        Fx.Case c = new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK).confirm(ConfirmField.CHEQUE_DATE, "2026-01-01")
                .correct(ConfirmField.PAYEE_NAME, "Test Payee Alpha").correct(ConfirmField.EXPECTED_PAYEE, "Test Payee Alpha");
        c.provider.down = true;
        c.dups.sameSha.add(OTHER);
        Map<RuleId, RuleResult> r = run(c);
        inconclusive(r.get(RuleId.ACCOUNT_STATUS), "BANKING_DATA_UNAVAILABLE");
        inconclusive(r.get(RuleId.CHEQUE_SERIES), "BANKING_DATA_UNAVAILABLE");
        inconclusive(r.get(RuleId.IFSC_BANK), "BANKING_DATA_UNAVAILABLE");
        check(r.get(RuleId.CHEQUE_DATE), Outcome.FAIL, Severity.WARNING, true, "CHEQUE_EXPIRED", POLICY);
        warnFail(r.get(RuleId.DUPLICATE), true, "DUPLICATE_FILE_SHA256", "BANKING_DATA_UNAVAILABLE");
        pass(r.get(RuleId.PAYEE_MATCH)); // uses only the operator-provided expected payee
    }

    @Test
    void S7_missingIfscLeavesTheOtherFiveRulesUntouched() {
        Fx.Case c = new Fx.Case().confirmAll().correct(ConfirmField.EXPECTED_PAYEE, "Test Payee Alpha").ocr(Fx.goodOcr().ifsc(null, null));
        Map<RuleId, RuleResult> r = run(c);
        inconclusive(r.get(RuleId.IFSC_BANK), "IFSC_MISSING");
        pass(r.get(RuleId.CHEQUE_SERIES));
        pass(r.get(RuleId.ACCOUNT_STATUS));
        pass(r.get(RuleId.PAYEE_MATCH));
        pass(r.get(RuleId.DUPLICATE));
        // the date rule passes too; its review flag stays on only because the date POLICY is unconfirmed (5.3), not because of the IFSC
        check(r.get(RuleId.CHEQUE_DATE), Outcome.PASS, Severity.INFO, true, POLICY);
    }

    @Test
    void S8_oneRuleThrows_theOtherFiveAreUnchanged() {
        Fx.Case c = new Fx.Case().confirmAll();
        Map<RuleId, RuleResult> baseline = run(c);
        ValidationRule boom = new ValidationRule() {
            @Override public RuleId id() { return RuleId.CHEQUE_DATE; }
            @Override public Set<Input> requiredInputs() { return Set.of(Input.DATE); }
            @Override public RuleResult evaluate(ValidationContext ctx) { throw new IllegalStateException("boom"); }
        };
        List<ValidationRule> rules = Fx.realRules().stream().map(x -> x.id() == RuleId.CHEQUE_DATE ? boom : x).toList();
        List<RuleResult> out = new ValidationEngine(rules, new EvidenceGuard()).evaluate(c.ctx());
        assertThat(out).hasSize(6);
        RuleResult date = out.stream().filter(x -> x.rule() == RuleId.CHEQUE_DATE).findFirst().orElseThrow();
        assertThat(date.outcome()).isEqualTo(Outcome.ERROR);
        assertThat(date.manualReview()).isTrue();
        out.stream().filter(x -> x.rule() != RuleId.CHEQUE_DATE).forEach(x -> assertThat(x).isEqualTo(baseline.get(x.rule())));
    }

    @Test
    void S9_priorMatchWithAnUnreliableNumberIsNotATrustedReference() {
        Fx.Case c = new Fx.Case().confirmAll();
        c.dups.refMatches.add(new DuplicateLookup.RunMatch(OTHER, false));
        RuleResult d = run(c).get(RuleId.DUPLICATE);
        inconclusive(d, "PRIOR_CHEQUE_NUMBER_UNRELIABLE");
        assertThat(d.detail()).containsEntry("indicativeMatch", true);
        assertThat(d.evidence()).anySatisfy(e -> assertThat(e.input()).isEqualTo("fileSha256")); // (a) still evaluated
    }

    /** S10 inputs: every rule reliably violated. */
    private static Fx.Case everythingViolated() {
        Fx.Case c = new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_CLOSED).confirm(ConfirmField.CHEQUE_DATE, "2026-01-01")
                .correct(ConfirmField.PAYEE_NAME, "Zed Quark").correct(ConfirmField.EXPECTED_PAYEE, "Rahul Sharma")
                .ocr(Fx.goodOcr().bank("ICICI BANK").ifsc("ICIC0MOCK01", 0.98)); // cheque IFSC differs in bank code from the account's registered IFSC
        c.dups.refMatches.add(new DuplicateLookup.RunMatch(OTHER, true));
        return c;
    }

    @Test
    void S10_everyRuleFailsAsAnOrdinaryWarningUnderTheShippedConfiguration() {
        Map<RuleId, RuleResult> r = run(everythingViolated());
        warnFail(r.get(RuleId.ACCOUNT_STATUS), true, "ACCOUNT_CLOSED");
        warnFail(r.get(RuleId.CHEQUE_SERIES), true, "CHEQUE_NUMBER_OUT_OF_SERIES");
        check(r.get(RuleId.CHEQUE_DATE), Outcome.FAIL, Severity.WARNING, true, "CHEQUE_EXPIRED", POLICY);
        warnFail(r.get(RuleId.PAYEE_MATCH), true, "PAYEE_MISMATCH");
        warnFail(r.get(RuleId.DUPLICATE), true, "DUPLICATE_CHEQUE_REFERENCE");
        warnFail(r.get(RuleId.IFSC_BANK), true, "IFSC_BANK_CODE_MISMATCH");
        RunSummary s = summary(r);
        assertThat(s.criticalFailure()).isFalse();
        assertThat(s.overall()).isEqualTo("NEEDS_REVIEW");
    }

    @Test
    void S11_TEST_ONLY_configurationMakesOnlyTheDuplicateReferenceCritical() {
        Fx.Case c = everythingViolated();
        c.props = Fx.props(RuleId.DUPLICATE); // TEST-ONLY: never shipped; proves the gate works and is isolated per rule
        c.provider.source = "STUB";
        Map<RuleId, RuleResult> r = run(c);
        check(r.get(RuleId.DUPLICATE), Outcome.FAIL, Severity.CRITICAL, true, "DUPLICATE_CHEQUE_REFERENCE");
        warnFail(r.get(RuleId.ACCOUNT_STATUS), true, "ACCOUNT_CLOSED");
        warnFail(r.get(RuleId.CHEQUE_SERIES), true, "CHEQUE_NUMBER_OUT_OF_SERIES");
        check(r.get(RuleId.CHEQUE_DATE), Outcome.FAIL, Severity.WARNING, true, "CHEQUE_EXPIRED", POLICY);
        warnFail(r.get(RuleId.PAYEE_MATCH), true, "PAYEE_MISMATCH");
        warnFail(r.get(RuleId.IFSC_BANK), true, "IFSC_BANK_CODE_MISMATCH");
        RunSummary s = summary(r);
        assertThat(s.criticalFailure()).isTrue();
        assertThat(s.overall()).isEqualTo("HAS_CRITICAL_FAILURE");
    }

    @Test
    void S12_confirmingThePayeeChangesOnlyThePayeeResult() {
        Fx.Case before = payeeUnconfirmed();
        Fx.Case after = payeeUnconfirmed().correct(ConfirmField.PAYEE_NAME, "Test Payee Alpha");
        Map<RuleId, RuleResult> b = run(before), a = run(after);
        assertThat(b.get(RuleId.PAYEE_MATCH).outcome()).isEqualTo(Outcome.INCONCLUSIVE);
        assertThat(a.get(RuleId.PAYEE_MATCH).outcome()).isEqualTo(Outcome.PASS);
        for (RuleId id : RuleId.values()) {
            if (id != RuleId.PAYEE_MATCH) assertThat(a.get(id)).as(id.name()).isEqualTo(b.get(id));
        }
    }
}
