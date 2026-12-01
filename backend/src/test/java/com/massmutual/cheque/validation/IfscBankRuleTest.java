package com.massmutual.cheque.validation;

import static com.massmutual.cheque.validation.RuleAsserts.check;
import static com.massmutual.cheque.validation.RuleAsserts.inconclusive;
import static com.massmutual.cheque.validation.RuleAsserts.pass;
import static com.massmutual.cheque.validation.RuleAsserts.warnFail;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 5.6: strict IFSC format only; never CRITICAL; the OCR bank-name proxy is informational. */
class IfscBankRuleTest {

    private RuleResult run(Fx.Case c) { return Fx.run(c).get(RuleId.IFSC_BANK); }

    private Fx.Case ifsc(String v, Double conf) { return new Fx.Case().ocr(Fx.goodOcr().ifsc(v, conf)); }

    @Test
    void matchingConfirmedAccountPasses() {
        pass(run(new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK)));
    }

    @Test
    void differentBranchOrBankFails() {
        warnFail(run(new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_BRANCH2)), true, "IFSC_ACCOUNT_MISMATCH");
        warnFail(run(new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, "999900000003")), true, "IFSC_BANK_CODE_MISMATCH");
    }

    @Test
    void withoutAConfirmedAccountOnlyTheReferenceIsChecked() {
        pass(run(new Fx.Case()), "ACCOUNT_NOT_CONFIRMED");
        inconclusive(run(ifsc("HDFC0001234", 0.98)), "IFSC_NOT_IN_REFERENCE", "ACCOUNT_NOT_CONFIRMED", "BANK_NAME_NOT_CORROBORATED"); // OCR bank says Axis, IFSC says another bank
    }

    @Test
    void malformedIfscIsADataAnomalyNotAPassOrFail() {
        for (String bad : new String[] {"UTIBO123456", "utib0mock01", "UTIB0MOCK0", "UTIB0MOCK012", "1234567890A"}) {
            assertThat(run(ifsc(bad, 0.98)).outcome()).as(bad).isEqualTo(Outcome.ERROR);
        }
    }

    @Test
    void missingOrFlaggedIfscIsInconclusive() {
        inconclusive(run(ifsc(null, null)), "IFSC_MISSING");
        inconclusive(run(ifsc("UTIB0MOCK01", 0.50)), "IFSC_LOW_RELIABILITY");
        // a flagged IFSC cannot FAIL even against a confirmed account with a different IFSC
        Fx.Case c = ifsc("ICIC0MOCK01", 0.50).confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK);
        inconclusive(run(c), "IFSC_LOW_RELIABILITY");
    }

    @Test
    void theBankNameProxyIsInformationalOnly() {
        RuleResult r = run(new Fx.Case().ocr(Fx.goodOcr().bank("ICICI BANK")));
        pass(r, "ACCOUNT_NOT_CONFIRMED", "BANK_NAME_NOT_CORROBORATED");
        assertThat(r.evidence()).filteredOn(e -> e.input().equals("bankName")).allSatisfy(e -> assertThat(e.role()).isEqualTo(EvidenceRole.INFORMATIONAL));
        pass(run(new Fx.Case().ocr(Fx.goodOcr().bank(null))), "ACCOUNT_NOT_CONFIRMED"); // unsupported bank: no code, no failure
    }

    @Test
    void bankingOutageIsInconclusive() {
        Fx.Case c = new Fx.Case();
        c.provider.down = true;
        inconclusive(run(c), "BANKING_DATA_UNAVAILABLE");
        Fx.Case withAccount = new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK);
        withAccount.provider.down = true;
        inconclusive(run(withAccount), "BANKING_DATA_UNAVAILABLE");
    }

    @Test
    void neverCriticalEvenWithEveryPolicyFlagTrue_testOnly() {
        Fx.Case c = new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_BRANCH2);
        c.props = Fx.props(RuleId.values());
        c.provider.source = "STUB";
        check(run(c), Outcome.FAIL, Severity.WARNING, true, "IFSC_ACCOUNT_MISMATCH");
    }
}
