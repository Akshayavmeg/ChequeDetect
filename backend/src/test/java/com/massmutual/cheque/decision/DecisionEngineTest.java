package com.massmutual.cheque.decision;

import static com.massmutual.cheque.decision.DecisionFx.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.massmutual.cheque.decision.DecisionModel.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pure engine tests (no Spring, no database): every gate, the missing/stale/inconclusive/errored cases, and the rule that no unapproved policy can APPROVE or REJECT. */
class DecisionEngineTest {
    private final DecisionEngine engine = new DecisionEngine();

    private static List<String> codes(Result r) { return r.reasons().stream().map(Reason::code).toList(); }

    // ---- G0: missing, stale, failed, errored, unrecognised evidence ----------------------------------------------------------------------------
    @Test
    void noM5RunRoutesToManualReviewNotAssessable() {
        Result r = engine.decide(inputs(null, fraud("NONE_RAISED", oneCompleted(), List.of())), SHIPPED);
        assertThat(r.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
        assertThat(r.riskCategory()).isEqualTo(RiskCategory.NOT_ASSESSABLE);
        assertThat(r.decidingGate()).isEqualTo("G0");
        assertThat(codes(r)).contains("M5_NOT_RUN");
        assertThat(r.evidence().m5()).isEqualTo(SourceState.MISSING);
    }

    @Test
    void aFailedM5RunIsNotUsable() {
        M5 failed = new M5(M5_ID, "FAILED", null, false, false, T0, T0, "NONE", List.of());
        assertThat(codes(engine.decide(inputs(failed, fraud("NONE_RAISED", oneCompleted(), List.of())), SHIPPED))).contains("M5_RUN_FAILED");
    }

    @Test
    void aStaleM5RunIsNotUsable() {
        Inputs ocrChanged = new Inputs(T0.plusHours(1), M5_ID, m5(allPass()), ALL_CONFIRMED, T0, fraud("NONE_RAISED", oneCompleted(), List.of()));
        Result r = engine.decide(ocrChanged, policy(true, Set.of()));
        assertThat(codes(r)).contains("M5_STALE_INPUT");
        assertThat(r.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
        Inputs confirmedAfter = new Inputs(T0, M5_ID, m5(allPass()), ALL_CONFIRMED, T0.plusMinutes(5), fraud("NONE_RAISED", oneCompleted(), List.of())); // confirmation after the M5 run
        assertThat(codes(engine.decide(confirmedAfter, policy(true, Set.of())))).contains("M5_STALE_INPUT");
    }

    @Test
    void anErroredOrUnrecognisedM5RuleIsFailSafe() {
        List<Rule> rules = new ArrayList<>(allPass());
        rules.set(1, new Rule("ACCOUNT_STATUS", "ERROR", "INFO", false, List.of("BANKING_DATA_UNAVAILABLE")));
        Result r = engine.decide(inputs(m5(rules), fraud("NONE_RAISED", oneCompleted(), List.of())), policy(true, Set.of()));
        assertThat(codes(r)).contains("M5_RULE_ERROR");
        assertThat(r.reasons().stream().filter(x -> x.code().equals("M5_RULE_ERROR")).findFirst().orElseThrow().codes()).contains("BANKING_DATA_UNAVAILABLE"); // reason codes preserved
        List<Rule> odd = new ArrayList<>(allPass());
        odd.set(0, new Rule("CHEQUE_SERIES", "SOMETHING_NEW", "INFO", false, List.of()));
        assertThat(codes(engine.decide(inputs(m5(odd), fraud("NONE_RAISED", oneCompleted(), List.of())), policy(true, Set.of())))).contains("M5_INPUT_UNRECOGNISED");
    }

    @Test
    void missingRunningFailedStaleOrErroredFraudEvidenceNeverApproves() {
        Policy open = policy(true, Set.of());
        assertThat(codes(engine.decide(inputs(m5(allPass()), null), open))).contains("FRAUD_NOT_RUN");
        assertThat(codes(engine.decide(inputs(m5(allPass()), new Fraud(FRAUD_ID, "RUNNING", null, null, M5_ID, T0, List.of(), List.of())), open))).contains("FRAUD_RUN_IN_PROGRESS");
        assertThat(codes(engine.decide(inputs(m5(allPass()), new Fraud(FRAUD_ID, "FAILED", "FRAUD_BUSY", null, M5_ID, T0, List.of(), List.of())), open))).contains("FRAUD_RUN_FAILED");
        Fraud staleM5 = new Fraud(FRAUD_ID, "COMPLETED", null, "NONE_RAISED", UUID.randomUUID(), T0, oneCompleted(), List.of()); // analysed against another M5 run
        assertThat(codes(engine.decide(inputs(m5(allPass()), staleM5), open))).contains("FRAUD_STALE_INPUT");
        Fraud staleOcr = new Fraud(FRAUD_ID, "COMPLETED", null, "NONE_RAISED", M5_ID, T0.minusHours(1), oneCompleted(), List.of());
        assertThat(codes(engine.decide(inputs(m5(allPass()), staleOcr), open))).contains("FRAUD_STALE_INPUT");
        Fraud errored = fraud("NONE_RAISED", modules("ERROR", "COMPLETED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED"), List.of());
        Result r = engine.decide(inputs(m5(allPass()), errored), open);
        assertThat(codes(r)).contains("FRAUD_MODULE_ERROR");
        assertThat(r.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
        Fraud odd = fraud("NONE_RAISED", oneCompleted(), List.of(new Finding("TAMPERING", "NEW_TIER", "X", null)));
        assertThat(codes(engine.decide(inputs(m5(allPass()), odd), open))).contains("FRAUD_INPUT_UNRECOGNISED");
    }

    // ---- G1: confirmed critical failure --------------------------------------------------------------------------------------------------------
    @Test
    void b3EveryCriticalRuleFailureRoutesToManualReviewAndNeverToRejection() {
        int checked = 0;
        for (String rule : List.of("ACCOUNT_STATUS", "CHEQUE_SERIES", "CHEQUE_DATE", "DUPLICATE")) {
            List<Rule> rules = new ArrayList<>(allPass());
            rules.replaceAll(r -> r.rule().equals(rule) ? new Rule(rule, "FAIL", "CRITICAL", true, List.of("REASON_FOR_" + rule)) : r);
            Inputs in = inputs(m5(true, true, rules), fraud("NONE_RAISED", oneCompleted(), List.of()));
            for (Policy p : List.of(SHIPPED, policy(true, Set.of()), policy(true, Set.of("DUPLICATE")))) {
                Result r = engine.decide(in, p);
                assertThat(r.recommendation()).as(rule).isEqualTo(Recommendation.MANUAL_REVIEW);
                assertThat(r.riskCategory()).isEqualTo(RiskCategory.BLOCKED);
                assertThat(r.decidingGate()).isEqualTo("G1");
                assertThat(r.reasons().get(0).codes()).containsExactly("REASON_FOR_" + rule);   // reason code preserved
                assertThat(r.reasons().get(0).refs()).containsExactly("m5.rule:" + rule);       // evidence reference preserved
                checked++;
            }
        }
        assertThat(checked).isEqualTo(12);
    }

    @Test
    void theHardGateIsReportedEvenWhenTheFraudRunIsMissing() {
        List<Rule> rules = new ArrayList<>(allPass());
        rules.set(0, new Rule("CHEQUE_SERIES", "FAIL", "CRITICAL", true, List.of("CHEQUE_SERIES_CANCELLED")));
        Result r = engine.decide(inputs(m5(true, true, rules), null), SHIPPED);
        assertThat(r.riskCategory()).isEqualTo(RiskCategory.BLOCKED);
        assertThat(r.decidingGate()).isEqualTo("G1");
    }

    // ---- G2: verified facts ---------------------------------------------------------------------------------------------------------------------
    @Test
    void anM5FailureOrManualReviewFlagForcesReviewButNeverRejects() {
        List<Rule> rules = new ArrayList<>(allPass());
        rules.set(4, new Rule("DUPLICATE", "FAIL", "WARNING", true, List.of("DUPLICATE_FILE_SHA256")));
        Result r = engine.decide(inputs(m5(false, true, rules), fraud("NONE_RAISED", oneCompleted(), List.of())), policy(true, Set.of()));
        assertThat(r.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
        assertThat(r.decidingGate()).isEqualTo("G2");
        assertThat(r.riskCategory()).isEqualTo(RiskCategory.ELEVATED_CONCERN);
        assertThat(codes(r)).contains("M5_RULE_FAILED");
    }

    @Test
    void aVerifiedM6DuplicateFindingForcesReviewWithItsReferencePreserved() {
        Fraud f = fraud("NONE_RAISED", oneCompleted(), List.of(new Finding("DUPLICATE", "VERIFIED_FINDING", "M5_DUPLICATE_FILE_SHA256", null)));
        Result r = engine.decide(inputs(m5(allPass()), f), policy(true, Set.of()));
        assertThat(r.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
        Reason why = r.reasons().stream().filter(x -> x.code().equals("M6_VERIFIED_FINDING")).findFirst().orElseThrow();
        assertThat(why.refs()).containsExactly("m6.finding:DUPLICATE/M5_DUPLICATE_FILE_SHA256");
        assertThat(why.codes()).containsExactly("M5_DUPLICATE_FILE_SHA256");
    }

    // ---- G3: indicators ---------------------------------------------------------------------------------------------------------------------------
    @Test
    void aLoneWeakIndicatorDoesNotChangeTheRecommendation() {
        Fraud f = fraud("NONE_RAISED", oneCompleted(), List.of(new Finding("ANOMALY", "SUSPICIOUS_INDICATOR", "NEW_PAYEE_FOR_ACCOUNT", "WEAK")));
        Result r = engine.decide(inputs(m5(allPass()), f), policy(true, Set.of()));
        assertThat(r.recommendation()).as("only an approved policy and complete coverage decide, not the weak indicator").isEqualTo(Recommendation.APPROVE);
        assertThat(r.reasons().stream().filter(x -> x.code().equals("M6_INDICATOR_WEAK")).findFirst().orElseThrow().effect()).isEqualTo(Effect.INFORMATIONAL);
    }

    @Test
    void theM6BandDrivesPriorityAndNeverRejects() {
        Fraud el = fraud("ELEVATED", oneCompleted(), List.of(new Finding("PATTERNS", "SUSPICIOUS_INDICATOR", "ACCOUNT_BURST", "MODERATE")));
        Result a = engine.decide(inputs(m5(allPass()), el), policy(true, Set.of()));
        assertThat(a.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
        assertThat(a.riskCategory()).isEqualTo(RiskCategory.ELEVATED_CONCERN);
        assertThat(a.decidingGate()).isEqualTo("G3");
        Result h = engine.decide(inputs(m5(allPass()), fraud("HIGH", oneCompleted(), List.of())), policy(true, Set.of()));
        assertThat(h.riskCategory()).isEqualTo(RiskCategory.HIGH_CONCERN);
        assertThat(h.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
    }

    @Test
    void aVerifiedFactPlusAnIndependentModerateIndicatorIsHighConcern() {
        Fraud f = fraud("NONE_RAISED", oneCompleted(), List.of(new Finding("DUPLICATE", "VERIFIED_FINDING", "M5_DUPLICATE_FILE_SHA256", null),
                new Finding("ANOMALY", "SUSPICIOUS_INDICATOR", "AMOUNT_HIGH_FOR_ACCOUNT", "MODERATE")));
        assertThat(engine.decide(inputs(m5(allPass()), f), SHIPPED).riskCategory()).isEqualTo(RiskCategory.HIGH_CONCERN);
    }

    // ---- G4: coverage; INCONCLUSIVE and NOT_ASSESSED ------------------------------------------------------------------------------------------
    @Test
    void b4ACompletedFraudModuleIsNotMandatoryForApproval() {
        Inputs in = inputs(m5(allPass()), fraud("NONE_RAISED", noneAssessed(), List.of()));   // every module not assessed (switched off)
        Result r = engine.decide(in, policy(true, Set.of()));
        assertThat(r.recommendation()).isEqualTo(Recommendation.APPROVE);
        assertThat(r.riskCategory()).isEqualTo(RiskCategory.NO_CONCERN_IDENTIFIED);
        assertThat(r.evidence().coverageComplete()).isTrue();
        assertThat(codes(r)).contains("MODULE_NOT_ASSESSED").doesNotContain("NO_FRAUD_MODULE_ASSESSED");
        assertThat(r.reasons().stream().filter(x -> x.code().equals("MODULE_NOT_ASSESSED")).findFirst().orElseThrow().effect()).isEqualTo(Effect.INFORMATIONAL);
        assertThat(r.reasons().stream().filter(x -> x.code().equals("MODULE_NOT_ASSESSED")).findFirst().orElseThrow().codes()).contains("MODULE_DISABLED"); // module reason preserved
        assertThat(r.reasons().stream().noneMatch(x -> x.effect() == Effect.BLOCKS_APPROVAL)).isTrue();
        assertThat(engine.decide(in, SHIPPED).recommendation()).as("the shipped policy has not switched approval on").isEqualTo(Recommendation.MANUAL_REVIEW);
    }

    @Test
    void b4RequiredValidationEvidenceThatIsMissingStaleErroredOrInconclusiveBlocksApproval() {
        Fraud ok = fraud("NONE_RAISED", noneAssessed(), List.of());
        Policy open = policy(true, Set.of());
        List<Rule> err = new ArrayList<>(allPass()); err.set(1, new Rule("ACCOUNT_STATUS", "ERROR", "INFO", false, List.of()));
        List<Rule> inc = new ArrayList<>(allPass()); inc.set(3, new Rule("PAYEE_MATCH", "INCONCLUSIVE", "INFO", false, List.of()));
        List<Inputs> blocked = List.of(
                inputs(null, ok),                                                                                       // missing
                inputs(new M5(M5_ID, "FAILED", null, false, false, T0, T0, "NONE", List.of()), ok),                    // failed
                new Inputs(T0.plusHours(1), M5_ID, m5(allPass()), ALL_CONFIRMED, T0, ok),                              // stale: OCR changed
                new Inputs(T0, M5_ID, m5(allPass()), ALL_CONFIRMED, T0.plusMinutes(9), ok),                            // stale: confirmed after the run
                inputs(m5(err), ok), inputs(m5(inc), ok));                                                              // errored / inconclusive rule
        for (Inputs in : blocked) assertThat(engine.decide(in, open).recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
    }

    @Test
    void b4AllFourOperatorConfirmationsAreRequired() {
        Fraud ok = fraud("NONE_RAISED", noneAssessed(), List.of());
        for (String field : List.of("ACCOUNT_NUMBER", "PAYEE_NAME", "CHEQUE_DATE", "AMOUNT")) {
            Map<String, String> missing = new HashMap<>(ALL_CONFIRMED); missing.remove(field);
            Map<String, String> unreadable = new HashMap<>(ALL_CONFIRMED); unreadable.put(field, "MARKED_UNREADABLE");
            for (Map<String, String> c : List.of(missing, unreadable)) {
                Result r = engine.decide(new Inputs(T0, M5_ID, m5(allPass()), c, T0, ok), policy(true, Set.of()));
                assertThat(r.recommendation()).as(field).isEqualTo(Recommendation.MANUAL_REVIEW);
                assertThat(r.evidence().coverageGaps()).contains("CONFIRMATION_INCOMPLETE:" + field);
            }
        }
        assertThat(engine.decide(inputs(m5(allPass()), ok), policy(true, Set.of())).recommendation()).isEqualTo(Recommendation.APPROVE);
    }

    @Test
    void b4OtherSafetyGatesStayEvenThoughNoFraudModuleIsRequired() {
        Policy open = policy(true, Set.of());
        List<Fraud> notUsable = java.util.Arrays.asList(
                new Fraud(FRAUD_ID, "RUNNING", null, null, M5_ID, T0, List.of(), List.of()),
                new Fraud(FRAUD_ID, "FAILED", "X", null, M5_ID, T0, List.of(), List.of()),
                new Fraud(FRAUD_ID, "COMPLETED", null, "NONE_RAISED", UUID.randomUUID(), T0, noneAssessed(), List.of()),             // stale against another M5 run
                new Fraud(FRAUD_ID, "COMPLETED", null, "NONE_RAISED", M5_ID, T0.minusHours(1), noneAssessed(), List.of()),          // stale OCR
                fraud("NONE_RAISED", modules("ERROR", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED"), List.of()),  // errored module
                fraud("NONE_RAISED", modules("INCONCLUSIVE", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED"), List.of()), // inconclusive module
                fraud("NONE_RAISED", noneAssessed(), List.of(new Finding("TAMPERING", "INCONCLUSIVE", "IMAGE_NOT_SUITABLE", null))),
                fraud("NONE_RAISED", noneAssessed(), List.of(new Finding("DUPLICATE", "VERIFIED_FINDING", "M5_DUPLICATE_FILE_SHA256", null))),
                fraud("NONE_RAISED", noneAssessed(), List.of(new Finding("ANOMALY", "SUSPICIOUS_INDICATOR", "AMOUNT_HIGH_FOR_ACCOUNT", "MODERATE"))),
                fraud("ELEVATED", noneAssessed(), List.of()), fraud("HIGH", noneAssessed(), List.of()), null);
        for (Fraud f : notUsable) assertThat(engine.decide(inputs(m5(allPass()), f), open).recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
    }

    @Test
    void inconclusiveModulesNeitherRaiseNorLowerConcernButBlockApproval() {
        Fraud f = fraud("NONE_RAISED", modules("INCONCLUSIVE", "INCONCLUSIVE", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED"), List.of());
        Result r = engine.decide(inputs(m5(allPass()), f), policy(true, Set.of()));
        assertThat(r.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
        assertThat(codes(r)).contains("MODULE_INCONCLUSIVE");
        assertThat(r.riskCategory()).isEqualTo(RiskCategory.NOT_ASSESSABLE);
    }

    @Test
    void aRequiredModuleThatWasNotCompletedBlocksApproval() {
        Result r = engine.decide(inputs(m5(allPass()), fraud("NONE_RAISED", oneCompleted(), List.of())), policy(true, Set.of("SIGNATURE")));
        assertThat(r.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
        assertThat(r.evidence().coverageGaps()).contains("REQUIRED_MODULE_NOT_ASSESSED:SIGNATURE");
    }

    @Test
    void incompleteOrUnreadableConfirmationsBlockApproval() {
        Map<String, String> partial = new HashMap<>(ALL_CONFIRMED);
        partial.remove("PAYEE_NAME");
        partial.put("CHEQUE_DATE", "MARKED_UNREADABLE");
        Inputs in = new Inputs(T0, M5_ID, m5(allPass()), partial, T0, fraud("NONE_RAISED", oneCompleted(), List.of()));
        Result r = engine.decide(in, policy(true, Set.of()));
        assertThat(r.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
        assertThat(r.evidence().coverageGaps()).contains("CONFIRMATION_INCOMPLETE:PAYEE_NAME", "CONFIRMATION_INCOMPLETE:CHEQUE_DATE");
    }

    @Test
    void anInconclusiveM5RuleBlocksApproval() {
        List<Rule> rules = new ArrayList<>(allPass());
        rules.set(3, new Rule("PAYEE_MATCH", "INCONCLUSIVE", "INFO", false, List.of("PAYEE_NOT_CONFIRMED")));
        Result r = engine.decide(inputs(m5(rules), fraud("NONE_RAISED", oneCompleted(), List.of())), policy(true, Set.of()));
        assertThat(r.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
        assertThat(codes(r)).contains("RULE_INCONCLUSIVE");
    }

    // ---- G5 and the central safety property ---------------------------------------------------------------------------------------------------------
    @Test
    void withTheShippedPolicyEvenTheCleanestEvidenceRoutesToManualReview() {
        Result r = engine.decide(clean(), SHIPPED);
        assertThat(r.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
        assertThat(r.decidingGate()).isEqualTo("G5");
        assertThat(codes(r)).contains("APPROVAL_POLICY_NOT_CONFIRMED");
        assertThat(r.riskCategory()).isEqualTo(RiskCategory.NO_CONCERN_IDENTIFIED);
    }

    @Test
    void onlyAConfirmedApprovalPolicyOverCleanCompleteEvidenceApproves() {
        assertThat(engine.decide(clean(), policy(true, Set.of())).recommendation()).isEqualTo(Recommendation.APPROVE);
    }

    private List<M5> m5Variants() {
        List<Rule> fail = new ArrayList<>(allPass()); fail.set(5, new Rule("IFSC_BANK", "FAIL", "WARNING", false, List.of("IFSC_BANK_CODE_MISMATCH")));
        List<Rule> crit = new ArrayList<>(allPass()); crit.set(1, new Rule("ACCOUNT_STATUS", "FAIL", "CRITICAL", true, List.of("ACCOUNT_CLOSED")));
        List<Rule> err = new ArrayList<>(allPass()); err.set(1, new Rule("ACCOUNT_STATUS", "ERROR", "INFO", false, List.of()));
        List<Rule> inc = new ArrayList<>(allPass()); inc.set(3, new Rule("PAYEE_MATCH", "INCONCLUSIVE", "INFO", false, List.of()));
        List<Rule> odd = new ArrayList<>(allPass()); odd.set(0, new Rule("CHEQUE_SERIES", "WAT", "INFO", false, List.of()));
        List<Rule> flagged = new ArrayList<>(allPass()); flagged.set(2, new Rule("CHEQUE_DATE", "PASS", "INFO", true, List.of()));
        java.util.ArrayList<M5> v = new java.util.ArrayList<>();
        v.add(null);
        v.add(new M5(M5_ID, "FAILED", null, false, false, T0, T0, "NONE", List.of()));
        v.add(m5(allPass()));
        v.add(m5(false, true, allPass()));
        v.add(m5(fail)); v.add(m5(true, true, crit)); v.add(m5(err)); v.add(m5(inc)); v.add(m5(odd)); v.add(m5(false, false, flagged));
        v.add(new M5(M5_ID, "COMPLETED", "ALL_PASSED", false, false, T0.minusDays(1), T0.plusMinutes(1), "NONE", allPass())); // stale OCR
        return v;
    }

    private List<Fraud> fraudVariants() {
        List<Fraud> v = new ArrayList<>();
        v.add(null);
        v.add(new Fraud(FRAUD_ID, "RUNNING", null, null, M5_ID, T0, List.of(), List.of()));
        v.add(new Fraud(FRAUD_ID, "FAILED", "X", null, M5_ID, T0, List.of(), List.of()));
        v.add(fraud("NONE_RAISED", noneAssessed(), List.of()));
        v.add(fraud("NONE_RAISED", oneCompleted(), List.of()));
        v.add(fraud("NONE_RAISED", modules("INCONCLUSIVE", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED"), List.of()));
        v.add(fraud("NONE_RAISED", modules("ERROR", "COMPLETED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED"), List.of()));
        v.add(new Fraud(FRAUD_ID, "COMPLETED", null, "NONE_RAISED", UUID.randomUUID(), T0, oneCompleted(), List.of()));
        v.add(fraud("NONE_RAISED", oneCompleted(), List.of(new Finding("DUPLICATE", "VERIFIED_FINDING", "M5_DUPLICATE_FILE_SHA256", null))));
        v.add(fraud("NONE_RAISED", oneCompleted(), List.of(new Finding("ANOMALY", "SUSPICIOUS_INDICATOR", "NEW_PAYEE_FOR_ACCOUNT", "WEAK"))));
        v.add(fraud("NONE_RAISED", oneCompleted(), List.of(new Finding("PATTERNS", "SUSPICIOUS_INDICATOR", "ACCOUNT_BURST", "MODERATE"))));
        v.add(fraud("ELEVATED", oneCompleted(), List.of())); v.add(fraud("HIGH", oneCompleted(), List.of()));
        v.add(fraud("NONE_RAISED", oneCompleted(), List.of(new Finding("TAMPERING", "INCONCLUSIVE", "IMAGE_NOT_SUITABLE", null))));
        v.add(fraud("ODD_BAND", oneCompleted(), List.of()));
        return v;
    }

    /** Independent statement of when an approval is allowed, written without reading the engine. */
    private static boolean mayApprove(Inputs in, Policy p) {
        M5 m = in.m5(); Fraud f = in.fraud();
        if (!p.approvalPolicyConfirmed() || m == null || f == null) return false;
        if (!"COMPLETED".equals(m.status()) || m.criticalFailure() || m.manualReviewRequired() || !java.util.Objects.equals(m.ocrProcessedAt(), in.currentOcrProcessedAt())) return false;
        if (m.rules().stream().anyMatch(r -> !r.outcome().equals("PASS") && !r.outcome().equals("NOT_APPLICABLE") || r.manualReview())) return false;
        if (!"COMPLETED".equals(f.status()) || !"NONE_RAISED".equals(f.reviewPriority()) || !f.ocrProcessedAt().equals(in.currentOcrProcessedAt()) || !f.m5RunId().equals(in.currentM5RunId())) return false;
        if (f.findings().stream().anyMatch(x -> !x.tier().equals("SUSPICIOUS_INDICATOR") || !"WEAK".equals(x.strength()))) return false;
        if (f.modules().stream().anyMatch(x -> x.status().equals("ERROR") || x.status().equals("INCONCLUSIVE"))) return false;
        for (String req : p.requiredFraudModules()) if (f.modules().stream().noneMatch(x -> x.module().equals(req) && x.status().equals("COMPLETED"))) return false;
        return p.requiredConfirmations().stream().allMatch(c -> "CONFIRMED_AS_READ".equals(in.confirmations().get(c)) || "CORRECTED".equals(in.confirmations().get(c)));
    }

    @Test
    void noInputCombinationCanApproveOrRejectUnderTheShippedPolicy() {
        int n = 0;
        for (M5 m : m5Variants()) for (Fraud f : fraudVariants()) for (Map<String, String> conf : List.of(ALL_CONFIRMED, Map.<String, String>of(), Map.of("ACCOUNT_NUMBER", "MARKED_UNREADABLE"))) {
            Result r = engine.decide(new Inputs(T0, M5_ID, m, conf, T0, f), SHIPPED);
            assertThat(r.recommendation()).as("shipped policy, m5=%s fraud=%s", m == null ? null : m.status(), f == null ? null : f.status()).isEqualTo(Recommendation.MANUAL_REVIEW);
            n++;
        }
        assertThat(n).isGreaterThan(300);
    }

    @Test
    void approvalIsReachableExactlyWhenItsConditionsHoldAndRejectionIsNeverRecommended() {
        Policy[] policies = {policy(true, Set.of()), policy(true, Set.of("DUPLICATE")), policy(true, Set.of("ANOMALY")), policy(false, Set.of()), SHIPPED};
        int approvals = 0, evaluated = 0;
        for (Policy p : policies) for (M5 m : m5Variants()) for (Fraud f : fraudVariants()) for (Map<String, String> conf : List.of(ALL_CONFIRMED, Map.<String, String>of())) {
            Inputs in = new Inputs(T0, M5_ID, m, conf, T0, f);
            Result r = engine.decide(in, p);
            assertThat(r.recommendation() == Recommendation.APPROVE).as("approve iff the independent oracle allows it: policy=%d m5=%d fraud=%d conf=%d gaps=%s codes=%s", java.util.Arrays.asList(policies).indexOf(p), m5Variants().indexOf(m), fraudVariants().indexOf(f), conf.size(), r.evidence().coverageGaps(), codes(r)).isEqualTo(mayApprove(in, p));
            assertThat(r.recommendation()).as("B-3 and B-5: no rule and no evidence can produce a rejection recommendation").isNotEqualTo(Recommendation.REJECT);
            if (r.recommendation() == Recommendation.APPROVE) approvals++;
            evaluated++;
        }
        assertThat(approvals).isPositive();
        assertThat(evaluated).isGreaterThan(1000);
    }

    @Test
    void b5SoftEvidenceNeverRejectsAndOnlyRoutesToManualReviewThroughTheApprovedRules() {
        Policy open = policy(true, Set.of());
        for (Fraud soft : List.of(
                fraud("ELEVATED", oneCompleted(), List.of(new Finding("PATTERNS", "SUSPICIOUS_INDICATOR", "ACCOUNT_BURST", "MODERATE"))),
                fraud("HIGH", oneCompleted(), List.of(new Finding("PATTERNS", "SUSPICIOUS_INDICATOR", "ACCOUNT_BURST", "STRONG"), new Finding("ANOMALY", "SUSPICIOUS_INDICATOR", "AMOUNT_HIGH_FOR_ACCOUNT", "MODERATE"))),
                fraud("NONE_RAISED", oneCompleted(), List.of(new Finding("ANOMALY", "SUSPICIOUS_INDICATOR", "AMOUNT_HIGH_FOR_ACCOUNT", "MODERATE"))),
                fraud("HIGH", oneCompleted(), List.of(new Finding("DUPLICATE", "VERIFIED_FINDING", "M5_DUPLICATE_FILE_SHA256", null), new Finding("ANOMALY", "SUSPICIOUS_INDICATOR", "AMOUNT_HIGH_FOR_ACCOUNT", "MODERATE"))))) {
            Result r = engine.decide(inputs(m5(allPass()), soft), open);
            assertThat(r.recommendation()).isEqualTo(Recommendation.MANUAL_REVIEW);
            assertThat(r.reasons().stream().noneMatch(x -> x.effect().name().contains("REJECT"))).isTrue();
        }
        // a lone WEAK indicator follows the M6 rules: it is listed but does not by itself route the cheque (weak-indicator aggregation, B-6, is not approved)
        Result weak = engine.decide(inputs(m5(allPass()), fraud("NONE_RAISED", oneCompleted(), List.of(new Finding("ANOMALY", "SUSPICIOUS_INDICATOR", "NEW_PAYEE_FOR_ACCOUNT", "WEAK")))), open);
        assertThat(weak.recommendation()).isEqualTo(Recommendation.APPROVE);
        assertThat(codes(weak)).contains("M6_INDICATOR_WEAK");
    }

    @Test
    void b1AndB2EveryResultIsARecommendationWithTheApprovedWording() {
        for (Policy p : List.of(SHIPPED, policy(true, Set.of()))) {
            Result r = engine.decide(clean(), p);
            assertThat(r.limitations()).contains("RECOMMENDATION_ONLY");
            assertThat(r.riskCategory()).isEqualTo(RiskCategory.NO_CONCERN_IDENTIFIED);   // the category behind "No concern identified under the configured checks"
        }
        assertThat(java.util.Arrays.stream(RiskCategory.values()).map(Enum::name)).noneMatch(n -> n.contains("GENUINE") || n.contains("VERIFIED") || n.contains("SAFE") || n.contains("LOW_RISK"));
    }

    @Test
    void theEngineIsDeterministicAndKeepsReasonsInAStableOrder() {
        Inputs in = inputs(m5(false, true, allPass()), fraud("ELEVATED", oneCompleted(), List.of(new Finding("PATTERNS", "SUSPICIOUS_INDICATOR", "ACCOUNT_BURST", "MODERATE"))));
        assertThat(engine.decide(in, SHIPPED)).isEqualTo(engine.decide(in, SHIPPED));
    }

    @Test
    void everyReasonCarriesACodeASourceAndFixedWordingKey() {
        Result r = engine.decide(inputs(m5(false, true, allPass()), fraud("HIGH", noneAssessed(), List.of())), SHIPPED);
        assertThat(r.reasons()).isNotEmpty().allSatisfy(x -> {
            assertThat(x.code()).isNotBlank();
            assertThat(x.source()).isNotBlank();
            assertThat(x.textKey()).startsWith("decision.reason.");
        });
        assertThat(r.limitations()).contains("RECOMMENDATION_ONLY", "INDICATORS_ARE_NOT_PROOF_OF_FRAUD");
    }
}
