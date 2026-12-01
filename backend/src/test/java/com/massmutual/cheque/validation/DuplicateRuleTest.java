package com.massmutual.cheque.validation;

import static com.massmutual.cheque.validation.RuleAsserts.check;
import static com.massmutual.cheque.validation.RuleAsserts.inconclusive;
import static com.massmutual.cheque.validation.RuleAsserts.pass;
import static com.massmutual.cheque.validation.RuleAsserts.warnFail;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 5.5: the two initial checks - exact file SHA-256 and cheque reference within the system. */
class DuplicateRuleTest {

    private RuleResult run(Fx.Case c) { return Fx.run(c).get(RuleId.DUPLICATE); }

    private final UUID other = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final UUID other2 = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Test
    void exactFileDuplicateFailsAndReferencesTheMatchingCheque() {
        Fx.Case c = new Fx.Case().confirmAll();
        c.dups.sameSha.add(other);
        RuleResult r = run(c);
        warnFail(r, true, "DUPLICATE_FILE_SHA256");
        assertThat(r.references()).containsExactly(new Reference("CHEQUE", other.toString(), "FILE_SHA256"));
    }

    @Test
    void chequeReferenceDuplicateFailsAndReferencesTheMatchingCheque() {
        Fx.Case c = new Fx.Case().confirmAll();
        c.dups.refMatches.add(new DuplicateLookup.RunMatch(other, true));
        RuleResult r = run(c);
        warnFail(r, true, "DUPLICATE_CHEQUE_REFERENCE");
        assertThat(r.references()).containsExactly(new Reference("CHEQUE", other.toString(), "CHEQUE_REFERENCE"));
    }

    @Test
    void noMatchPasses() {
        pass(run(new Fx.Case().confirmAll()));
    }

    @Test
    void bothChecksCanFailTogether() {
        Fx.Case c = new Fx.Case().confirmAll();
        c.dups.sameSha.add(other);
        c.dups.refMatches.add(new DuplicateLookup.RunMatch(other2, true));
        RuleResult r = run(c);
        warnFail(r, true, "DUPLICATE_FILE_SHA256", "DUPLICATE_CHEQUE_REFERENCE");
        assertThat(r.references()).hasSize(2);
    }

    @Test
    void referenceCheckIsInconclusiveWithoutAConfirmedAccountOrANumber() {
        inconclusive(run(new Fx.Case()), "ACCOUNT_NOT_CONFIRMED");
        inconclusive(run(new Fx.Case().confirmAll().ocr(Fx.goodOcr().number(null, null))), "CHEQUE_NUMBER_MISSING");
        inconclusive(run(new Fx.Case().unreadable(ConfirmField.ACCOUNT_NUMBER)), "ACCOUNT_MARKED_UNREADABLE");
    }

    @Test
    void aFlaggedNumberIsIndicativeOnly() {
        Fx.Case c = new Fx.Case().confirmAll().ocr(Fx.goodOcr().number("100001", 0.40));
        c.dups.refMatches.add(new DuplicateLookup.RunMatch(other, true));
        RuleResult r = run(c);
        inconclusive(r, "CHEQUE_NUMBER_LOW_RELIABILITY");
        assertThat(r.detail()).containsEntry("indicativeMatch", true);
    }

    @Test
    void aPriorRunWithAnUnreliableNumberIsNotATrustedReference() {
        Fx.Case c = new Fx.Case().confirmAll();
        c.dups.refMatches.add(new DuplicateLookup.RunMatch(other, false));
        RuleResult r = run(c);
        inconclusive(r, "PRIOR_CHEQUE_NUMBER_UNRELIABLE");
        assertThat(r.detail()).containsEntry("indicativeMatch", true);
        assertThat(r.references()).isEmpty();
    }

    @Test
    void anInconclusiveReferenceCheckNeverMasksTheFileDuplicate() {
        Fx.Case c = new Fx.Case(); // account unconfirmed -> (b) inconclusive
        c.dups.sameSha.add(other);
        RuleResult r = run(c);
        check(r, Outcome.FAIL, Severity.WARNING, true, "DUPLICATE_FILE_SHA256", "ACCOUNT_NOT_CONFIRMED");
        assertThat(r.references()).hasSize(1);
        // the unavailable inputs of (b) are shown but informational, so they cannot downgrade (a)'s FAIL
        assertThat(r.evidence()).filteredOn(e -> e.input().equals("accountNumber")).allSatisfy(e -> assertThat(e.role()).isEqualTo(EvidenceRole.INFORMATIONAL));
    }

    @Test
    void theFileCheckIgnoresBankingOutageAndFlaggedNumbers() {
        Fx.Case c = new Fx.Case().confirmAll().ocr(Fx.goodOcr().number(null, null));
        c.provider.down = true;
        c.dups.sameSha.add(other);
        assertThat(run(c).outcome()).isEqualTo(Outcome.FAIL);
        assertThat(run(c).codes()).contains("DUPLICATE_FILE_SHA256");
    }

    @Test
    void criticalOnlyForTheReferenceCheckInATestOnlyConfiguration() {
        Fx.Case c = new Fx.Case().confirmAll();
        c.props = Fx.props(RuleId.DUPLICATE); // TEST-ONLY
        c.provider.source = "STUB";
        c.dups.sameSha.add(other);
        check(run(c), Outcome.FAIL, Severity.WARNING, true, "DUPLICATE_FILE_SHA256"); // file duplicates are never critical
        c.dups.refMatches.add(new DuplicateLookup.RunMatch(other2, true));
        check(run(c), Outcome.FAIL, Severity.CRITICAL, true, "DUPLICATE_FILE_SHA256", "DUPLICATE_CHEQUE_REFERENCE");
    }

    @Test
    void onlyTheTwoApprovedChecksExist_noBankRegisterNoPerceptualHash() {
        assertThat(Arrays.stream(DuplicateLookup.class.getDeclaredMethods()).map(Method::getName)).containsExactlyInAnyOrder("chequesWithSameSha", "runsWithReference");
    }
}
