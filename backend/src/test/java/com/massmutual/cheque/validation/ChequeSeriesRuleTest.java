package com.massmutual.cheque.validation;

import static com.massmutual.cheque.validation.RuleAsserts.inconclusive;
import static com.massmutual.cheque.validation.RuleAsserts.pass;
import static com.massmutual.cheque.validation.RuleAsserts.warnFail;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 5.1: cheque number against the cheque books of the confirmed account. */
class ChequeSeriesRuleTest {

    private RuleResult run(Fx.Case c) { return Fx.run(c).get(RuleId.CHEQUE_SERIES); }

    private Fx.Case withNumber(String n) {
        return new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK).ocr(Fx.goodOcr().number(n, 0.97));
    }

    @Test
    void numbersInsideAnIssuedRangePassInclusively() {
        pass(run(withNumber("100001")));
        pass(run(withNumber("100025")));
        pass(run(withNumber("100050")));
    }

    @Test
    void cancelledRangeFails() {
        warnFail(run(withNumber("100051")), true, "CHEQUE_SERIES_CANCELLED");
        warnFail(run(withNumber("100060")), true, "CHEQUE_SERIES_CANCELLED");
    }

    @Test
    void numbersOutsideEveryRangeFail() {
        warnFail(run(withNumber("100061")), true, "CHEQUE_NUMBER_OUT_OF_SERIES");
        warnFail(run(withNumber("099999")), true, "CHEQUE_NUMBER_OUT_OF_SERIES");
    }

    @Test
    void missingNumberOrAccountIsInconclusive() {
        inconclusive(run(withNumber(null)), "CHEQUE_NUMBER_MISSING");
        inconclusive(run(new Fx.Case()), "ACCOUNT_NOT_CONFIRMED");
        inconclusive(run(new Fx.Case().ocr(Fx.goodOcr().number(null, null))), "CHEQUE_NUMBER_MISSING", "ACCOUNT_NOT_CONFIRMED");
        inconclusive(run(new Fx.Case().unreadable(ConfirmField.ACCOUNT_NUMBER)), "ACCOUNT_MARKED_UNREADABLE");
        inconclusive(run(new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, "999900000099")), "ACCOUNT_NOT_FOUND");
    }

    @Test
    void ambiguousAccountIsInconclusive() {
        Fx.Case c = withNumber("100001");
        c.provider.acct("DUP", Fx.ACC_OK, "UTIB0MOCK01", "ACTIVE");
        inconclusive(run(c), "ACCOUNT_AMBIGUOUS");
    }

    @Test
    void anUnreliableNumberIsIndicativeOnly_neverPassOrFail() {
        // low confidence
        RuleResult low = run(new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK).ocr(Fx.goodOcr().number("100001", 0.50)));
        inconclusive(low, "CHEQUE_NUMBER_LOW_RELIABILITY");
        assertThat(low.detail()).containsEntry("inRange", true);
        // out of series but flagged: must not FAIL
        RuleResult lowOut = run(new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK).ocr(Fx.goodOcr().number("100999", 0.50)));
        inconclusive(lowOut, "CHEQUE_NUMBER_LOW_RELIABILITY");
        assertThat(lowOut.detail()).containsEntry("inRange", false);
        // Canara layout
        inconclusive(run(new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK).ocr(Fx.goodOcr().bank("CANARA BANK"))), "CHEQUE_NUMBER_LOW_RELIABILITY");
        // taken from a longer digit run
        Fx.Ocr longer = Fx.goodOcr();
        longer.reasons.add("CHEQUE_NUMBER_FROM_LONGER_DIGIT_RUN");
        inconclusive(run(new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK).ocr(longer)), "CHEQUE_NUMBER_LOW_RELIABILITY");
    }

    @Test
    void bankingOutageIsInconclusive() {
        Fx.Case down = withNumber("100001");
        down.provider.down = true; // outage before resolution
        inconclusive(run(down), "BANKING_DATA_UNAVAILABLE");

        Fx.Case late = withNumber("100001");
        ValidationContext ctx = late.ctx(); // resolved while up ...
        late.provider.down = true; // ... then the books lookup fails
        RuleResult r = new EvidenceGuard().check(Fx.realRules().get(0).evaluate(ctx), ctx);
        inconclusive(r, "BANKING_DATA_UNAVAILABLE");
    }
}
