package com.massmutual.cheque.validation;

import static com.massmutual.cheque.validation.RuleAsserts.check;
import static com.massmutual.cheque.validation.RuleAsserts.inconclusive;
import static com.massmutual.cheque.validation.RuleAsserts.pass;
import static com.massmutual.cheque.validation.RuleAsserts.warnFail;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 5.2: only an operator-confirmed account is used; the OCR account number is a suggestion. */
class AccountStatusRuleTest {

    private RuleResult run(Fx.Case c) { return Fx.run(c).get(RuleId.ACCOUNT_STATUS); }

    private Fx.Case confirmed(String number) { return new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, number); }

    @Test
    void activeAccountPasses() {
        RuleResult r = run(confirmed(Fx.ACC_OK));
        pass(r);
        assertThat(r.evidence()).extracting(Evidence::source).containsExactly(EvidenceSource.OPERATOR_CONFIRMED, EvidenceSource.AUTHORITATIVE_DATA);
    }

    @Test
    void closedAndFrozenAreOrdinaryWarningFailures() {
        warnFail(run(confirmed(Fx.ACC_CLOSED)), true, "ACCOUNT_CLOSED");
        warnFail(run(confirmed(Fx.ACC_FROZEN)), true, "ACCOUNT_FROZEN");
    }

    @Test
    void aConfirmedNumberAbsentFromTheBankDataFails() {
        warnFail(run(confirmed("999900000099")), true, "ACCOUNT_NOT_FOUND");
    }

    @Test
    void ambiguousMatchIsInconclusive() {
        Fx.Case c = confirmed(Fx.ACC_OK);
        c.provider.acct("DUP", Fx.ACC_OK, "UTIB0MOCK01", "ACTIVE"); // test double: two records for one number
        inconclusive(run(c), "ACCOUNT_AMBIGUOUS");
    }

    @Test
    void theOcrAccountNumberIsNeverUsedWhenUnconfirmed_evenOnAnExactMatch() {
        Fx.Case c = new Fx.Case(); // OCR reads exactly a real mock account, the operator confirmed nothing
        RuleResult r = run(c);
        inconclusive(r, "ACCOUNT_NOT_CONFIRMED");
        assertThat(r.detail()).containsEntry("suggestionAvailable", true);
        assertThat(r.evidence().get(0).source()).isEqualTo(EvidenceSource.OCR_UNVERIFIED);
    }

    @Test
    void suggestionFlagFollowsTheOcrReading() {
        assertThat(run(new Fx.Case().ocr(Fx.goodOcr().account(null, null))).detail()).containsEntry("suggestionAvailable", false);
        assertThat(run(new Fx.Case().ocr(Fx.goodOcr().account("999900000099", 0.9))).detail()).containsEntry("suggestionAvailable", false);
    }

    @Test
    void markedUnreadableIsInconclusive() {
        inconclusive(run(new Fx.Case().unreadable(ConfirmField.ACCOUNT_NUMBER)), "ACCOUNT_MARKED_UNREADABLE");
    }

    @Test
    void bankingOutageIsInconclusiveNeverFail() {
        Fx.Case c = confirmed(Fx.ACC_CLOSED);
        c.provider.down = true;
        inconclusive(run(c), "BANKING_DATA_UNAVAILABLE");
    }

    @Test
    void criticalNeedsAConfirmedPolicyAndANonMockSource_testOnly() {
        Fx.Case c = confirmed(Fx.ACC_CLOSED);
        c.props = Fx.props(RuleId.ACCOUNT_STATUS); // TEST-ONLY override
        warnFail(run(c), true, "ACCOUNT_CLOSED"); // source is MOCK: still WARNING
        c.provider.source = "STUB";
        check(run(c), Outcome.FAIL, Severity.CRITICAL, true, "ACCOUNT_CLOSED");
    }
}
