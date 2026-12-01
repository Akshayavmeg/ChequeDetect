package com.massmutual.cheque.validation;

import static com.massmutual.cheque.validation.RuleAsserts.check;
import static com.massmutual.cheque.validation.RuleAsserts.checkNa;
import static com.massmutual.cheque.validation.RuleAsserts.inconclusive;
import static com.massmutual.cheque.validation.RuleAsserts.pass;
import static com.massmutual.cheque.validation.RuleAsserts.warnFail;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 5.4: names are invented and generic. Unconfirmed OCR payee text never produces PASS or FAIL. */
class PayeeMatchRuleTest {

    private RuleResult run(Fx.Case c) { return Fx.run(c).get(RuleId.PAYEE_MATCH); }

    private Fx.Case operatorExpects(String expected, String confirmedPayee) {
        Fx.Case c = new Fx.Case().correct(ConfirmField.EXPECTED_PAYEE, expected);
        if (confirmedPayee != null) c.correct(ConfirmField.PAYEE_NAME, confirmedPayee);
        return c;
    }

    @Test
    void noExpectedPayeeIsNotApplicable_nothingIsInvented() {
        checkNa(run(new Fx.Case().confirm(ConfirmField.PAYEE_NAME, "Anyone Atall")), "PAYEE_NO_EXPECTED_VALUE");
        checkNa(run(new Fx.Case()), "PAYEE_NO_EXPECTED_VALUE");
    }

    @Test
    void exactAndNormalisedMatchesPass() {
        pass(run(operatorExpects("Rahul Sharma", "Rahul Sharma")));
        pass(run(operatorExpects("Rahul Sharma", "MR. RAHUL  SHARMA")));
        pass(run(operatorExpects("Rahul Sharma", "SHARMA RAHUL"))); // order tolerant
        pass(run(operatorExpects("Rahul Sharma", "M/s Rahul Sharma or bearer")));
        pass(run(operatorExpects("Rahul Sharma", "R Sharma"))); // initial vs full name
    }

    @Test
    void partialAndMismatchAreWarningFailuresOnConfirmedPayeesOnly() {
        RuleResult partial = run(operatorExpects("Rahul Sharma", "Rahul Sharmaaa"));
        warnFail(partial, true, "PAYEE_PARTIAL_MATCH");
        assertThat((Double) partial.detail().get("similarity")).isBetween(0.75, 0.92);
        warnFail(run(operatorExpects("Rahul Sharma", "Zed Quark")), true, "PAYEE_MISMATCH");
    }

    @Test
    void anUnconfirmedOcrPayeeIsIndicativeOnly_neverFailNorPass() {
        Fx.Case match = operatorExpects("Test Payee Alpha", null); // OCR reads "Test Payee Alpha", operator has not confirmed it
        RuleResult r = run(match);
        inconclusive(r, "PAYEE_NOT_CONFIRMED");
        assertThat(r.detail()).containsEntry("indicativeSimilarity", 1.0);
        assertThat(r.evidence()).anySatisfy(e -> assertThat(e.source()).isEqualTo(EvidenceSource.OCR_UNVERIFIED));

        Fx.Case far = operatorExpects("Rahul Sharma", null).ocr(Fx.goodOcr().payee("Zed Quark", 0.99));
        inconclusive(run(far), "PAYEE_NOT_CONFIRMED", "PAYEE_POSSIBLE_MISMATCH_UNCONFIRMED");
        assertThat(run(far).outcome()).isNotEqualTo(Outcome.FAIL);

        inconclusive(run(operatorExpects("Rahul Sharma", null).ocr(Fx.goodOcr().payee(null, null))), "PAYEE_NOT_CONFIRMED");
    }

    @Test
    void unreadablePayeeIsInconclusive() {
        Fx.Case c = operatorExpects("Rahul Sharma", null).unreadable(ConfirmField.PAYEE_NAME);
        inconclusive(run(c), "PAYEE_MARKED_UNREADABLE");
    }

    @Test
    void expectedPayeeFromTheMockAccountList() {
        pass(run(new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK).correct(ConfirmField.PAYEE_NAME, "Test Payee Beta")));
        RuleResult r = run(new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK).correct(ConfirmField.PAYEE_NAME, "Zed Quark"));
        warnFail(r, true, "PAYEE_MISMATCH");
        assertThat(r.evidence()).extracting(Evidence::source).contains(EvidenceSource.AUTHORITATIVE_DATA);
    }

    @Test
    void operatorAndAccountListAreCombined_bestScoreWins() {
        Fx.Case c = new Fx.Case().confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK).correct(ConfirmField.EXPECTED_PAYEE, "Other Name").correct(ConfirmField.PAYEE_NAME, "Test Payee Beta");
        pass(run(c));
    }

    @Test
    void anOutageDoesNotStopTheOperatorSuppliedExpectedPayee() {
        Fx.Case c = operatorExpects("Rahul Sharma", "Rahul Sharma").confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_OK);
        c.provider.down = true; // account cannot be resolved; the operator's expected payee is still usable
        pass(run(c));
    }

    @Test
    void neverCriticalEvenWithEveryPolicyFlagTrue_testOnly() {
        Fx.Case c = operatorExpects("Rahul Sharma", "Zed Quark");
        c.props = Fx.props(RuleId.values());
        c.provider.source = "STUB";
        check(run(c), Outcome.FAIL, Severity.WARNING, true, "PAYEE_MISMATCH");
    }
}
