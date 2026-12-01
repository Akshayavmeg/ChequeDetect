package com.massmutual.cheque.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.massmutual.cheque.fraud.module.DuplicateImportModule;
import com.massmutual.cheque.fraud.module.PatternsModule;
import com.massmutual.cheque.fraud.module.SignatureRegionModule;
import com.massmutual.cheque.fraud.module.TamperingModule;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Modules D, P, T, S with scripted inputs. */
class FraudModulesTest {
    private static final FraudData.DuplicateRef FILE_DUP = new FraudData.DuplicateRef(FraudFx.OTHER.toString(), "FILE_SHA256");
    private static final FraudData.DuplicateRef REF_DUP = new FraudData.DuplicateRef(FraudFx.OTHER2.toString(), "CHEQUE_REFERENCE");
    private final FraudEvidenceGuard guard = new FraudEvidenceGuard(FraudFx.all());
    private final FraudAiResponseValidator validator = new FraudAiResponseValidator(JsonMapper.builder().build());

    private static List<String> codes(ModuleResult r) { return r.findings().stream().map(Finding::code).toList(); }

    // ---- Module D: deterministic import only; near-duplicate disabled -------------------------------------------
    @Test
    void duplicateModuleImportsM5FactsReadOnlyWithReferences() {
        FraudFx.Data d = new FraudFx.Data();
        d.m5 = FraudFx.Data.snapshot("ACC1", FILE_DUP, REF_DUP);
        ModuleResult r = guard.check(new DuplicateImportModule().run(FraudFx.CHEQUE, d));
        assertThat(r.status()).isEqualTo(ModuleStatus.COMPLETED);
        assertThat(codes(r)).containsExactlyInAnyOrder("NEAR_DUPLICATE_NOT_ASSESSED", "M5_DUPLICATE_FILE_SHA256", "M5_DUPLICATE_CHEQUE_REFERENCE");
        Finding file = r.findings().stream().filter(f -> f.code().equals("M5_DUPLICATE_FILE_SHA256")).findFirst().orElseThrow();
        assertThat(file.tier()).isEqualTo(Tier.VERIFIED_FINDING);
        assertThat(file.strength()).isNull();
        assertThat(file.references()).containsExactly(new FraudRef("CHEQUE", FraudFx.OTHER.toString(), "FILE_SHA256"));
        assertThat(r.limitations()).contains("DUPLICATE_IS_A_FACT_NOT_PROOF_OF_FRAUD", "NEAR_DUPLICATE_NOT_ASSESSED");
    }

    @Test
    void nearDuplicateIsAlwaysNotAssessed_noIndicatorEverExists() {
        FraudFx.Data d = new FraudFx.Data();
        d.m5 = FraudFx.Data.snapshot("ACC1");
        ModuleResult r = guard.check(new DuplicateImportModule().run(FraudFx.CHEQUE, d));
        Finding near = r.findings().stream().filter(f -> f.code().equals("NEAR_DUPLICATE_NOT_ASSESSED")).findFirst().orElseThrow();
        assertThat(near.tier()).isEqualTo(Tier.INCONCLUSIVE);
        assertThat(r.findings()).noneMatch(f -> f.tier() == Tier.SUSPICIOUS_INDICATOR);
        assertThat(r.limitations()).doesNotContain(FraudEvidenceGuard.REWRITTEN + ":1");
        // no fingerprint/similarity capability exists in the data port or the module
        assertThat(Arrays.stream(FraudData.class.getDeclaredMethods()).map(Method::getName)).noneMatch(n -> n.toLowerCase().contains("fingerprint") || n.toLowerCase().contains("similar"));
        assertThat(Arrays.stream(DuplicateImportModule.class.getDeclaredMethods()).map(Method::getName)).noneMatch(n -> n.toLowerCase().contains("hash") || n.toLowerCase().contains("distance"));
    }

    @Test
    void duplicateModuleIsInconclusiveWhenM5HasNotRun_andNeverInventsAFact() {
        ModuleResult r = new DuplicateImportModule().run(FraudFx.CHEQUE, new FraudFx.Data());
        assertThat(r.status()).isEqualTo(ModuleStatus.INCONCLUSIVE);
        assertThat(r.findings()).noneMatch(f -> f.tier() == Tier.VERIFIED_FINDING);
        assertThat(codes(r)).contains("M5_VALIDATION_NOT_RUN");
    }

    // ---- Module P ------------------------------------------------------------------------------------------------
    private ModuleResult patterns(FraudFx.Data d) { return guard.check(new PatternsModule(FraudFx.all()).run(FraudFx.CHEQUE, d)); }

    @Test
    void patternsAreWeakThenModerateAtTheConfiguredCounts_andNoneBelow() {
        FraudFx.Data d = new FraudFx.Data();
        d.m5 = FraudFx.Data.snapshot("ACC1");
        d.confirmed.put("PAYEE_NAME", "  test  payee ");
        d.confirmed.put("CHEQUE_DATE", "2026-11-20");
        d.burst = 4; d.payeeReuse = 2; d.dateCluster = 4;
        assertThat(patterns(d).findings()).isEmpty();
        d.burst = 5; d.payeeReuse = 3; d.dateCluster = 5;
        assertThat(patterns(d).findings()).extracting(Finding::code, Finding::strength)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("ACCOUNT_BURST", Strength.WEAK), org.assertj.core.groups.Tuple.tuple("PAYEE_REUSE_ACROSS_ACCOUNTS", Strength.WEAK), org.assertj.core.groups.Tuple.tuple("DATE_CLUSTER", Strength.WEAK));
        d.burst = 10; d.payeeReuse = 6; d.dateCluster = 10;
        assertThat(patterns(d).findings()).allSatisfy(f -> assertThat(f.strength()).isEqualTo(Strength.MODERATE));
    }

    @Test
    void everyPatternIndicatorStatesWhatItWasComparedWithAndIsNotFraudWording() {
        FraudFx.Data d = new FraudFx.Data();
        d.m5 = FraudFx.Data.snapshot("ACC1");
        d.confirmed.put("PAYEE_NAME", "X Y");
        d.confirmed.put("CHEQUE_DATE", "2026-11-20");
        d.burst = 10; d.payeeReuse = 10; d.dateCluster = 10;
        ModuleResult r = patterns(d);
        assertThat(r.findings()).hasSize(3).allSatisfy(f -> {
            assertThat(f.tier()).isEqualTo(Tier.SUSPICIOUS_INDICATOR);
            assertThat((String) f.detail().get("comparedWith")).isNotBlank();
        });
        assertThat(r.limitations()).contains("UNUSUAL_IS_NOT_FRAUDULENT", "THRESHOLDS_ARE_UNVALIDATED_ASSUMPTIONS", "AMOUNT_PATTERNS_ARE_OUT_OF_SCOPE");
        assertThat(r.limitations()).noneMatch(l -> l.startsWith(FraudEvidenceGuard.REWRITTEN));
    }

    @Test
    void patternsOnlyUseConfirmedData_unconfirmedPayeeAndDateAreSkippedNotGuessed() {
        FraudFx.Data d = new FraudFx.Data();
        d.m5 = FraudFx.Data.snapshot("ACC1");
        d.burst = 0; d.payeeReuse = 99; d.dateCluster = 99; // would be flagged if the unconfirmed values were used
        ModuleResult r = patterns(d);
        assertThat(r.findings()).isEmpty();
        assertThat(r.measurements().get("patternsSkipped").toString()).contains("PAYEE_NOT_CONFIRMED").contains("DATE_NOT_CONFIRMED");
    }

    @Test
    void patternsAreInconclusiveWithoutAConfirmedAccountOrM5() {
        FraudFx.Data none = new FraudFx.Data();
        assertThat(patterns(none).status()).isEqualTo(ModuleStatus.INCONCLUSIVE);
        FraudFx.Data noAccount = new FraudFx.Data();
        noAccount.m5 = FraudFx.Data.snapshot(null);
        noAccount.burst = 99;
        ModuleResult r = patterns(noAccount);
        assertThat(r.status()).isEqualTo(ModuleStatus.INCONCLUSIVE);
        assertThat(r.findings()).noneMatch(f -> f.tier() == Tier.SUSPICIOUS_INDICATOR);
    }

    @Test
    void patternsHaveNoAmountUploaderOrIpInput() {
        assertThat(Arrays.stream(FraudData.class.getDeclaredMethods()).map(Method::getName).map(String::toLowerCase))
                .noneMatch(n -> n.contains("amount") || n.contains("upload") || n.contains("ip") && !n.contains("description") || n.contains("signaturereference"));
        assertThat(Arrays.stream(FraudData.class.getDeclaredMethods()).map(Method::getName).map(String::toLowerCase)).noneMatch(n -> n.endsWith("ipaddress") || n.contains("remoteaddr"));
    }

    // ---- Module T --------------------------------------------------------------------------------------------------
    @Test
    void tamperingMapsFactsAndCapsTheIndicatorAtWeak() {
        FraudFx.Ai ai = new FraudFx.Ai();
        ModuleResult r = guard.check(new TamperingModule(ai, validator).run(FraudFx.CHEQUE, new FraudFx.Data()));
        assertThat(r.status()).isEqualTo(ModuleStatus.COMPLETED);
        assertThat(r.findings().stream().filter(f -> f.tier() == Tier.VERIFIED_FINDING).map(Finding::code)).containsExactlyInAnyOrder("SOFTWARE_TAG_PRESENT", "EDITOR_SOFTWARE_TAG");
        Finding i = r.findings().stream().filter(f -> f.tier() == Tier.SUSPICIOUS_INDICATOR).findFirst().orElseThrow();
        assertThat(i.strength()).isEqualTo(Strength.WEAK); // the AI said STRONG; the backend cap applies
        assertThat(i.regions()).containsExactly(new Region(1, List.of(10, 20, 100, 200)));
        assertThat((String) i.detail().get("comparedWith")).isEqualTo("flat background blocks of the same page");
        assertThat(r.limitations()).contains("NO_EVALUATION_DATA");
    }

    @Test
    void tamperingIsInconclusiveWhenTheImageIsNotSuitable_notClean() {
        FraudFx.Ai ai = new FraudFx.Ai();
        ai.integrity = FraudFx.INTEGRITY_NOT_APPLICABLE;
        ModuleResult r = new TamperingModule(ai, validator).run(FraudFx.CHEQUE, new FraudFx.Data());
        assertThat(r.status()).isEqualTo(ModuleStatus.INCONCLUSIVE);
        assertThat(codes(r)).contains("IMAGE_NOT_SUITABLE_FOR_PIXEL_CHECKS");
    }

    @Test
    void aCleanResultIsStillOnlyAnAbsenceOfIndicators() {
        FraudFx.Ai ai = new FraudFx.Ai();
        ai.integrity = FraudFx.INTEGRITY_CLEAN;
        ModuleResult r = new TamperingModule(ai, validator).run(FraudFx.CHEQUE, new FraudFx.Data());
        assertThat(r.status()).isEqualTo(ModuleStatus.COMPLETED);
        assertThat(r.findings()).isEmpty();
        assertThat(r.limitations()).contains("UNCALIBRATED_THRESHOLDS");
    }

    // ---- Module S -----------------------------------------------------------------------------------------------------
    @Test
    void signatureModuleLocatesAndAssessesQualityButNeverCompares() {
        FraudFx.Ai ai = new FraudFx.Ai();
        FraudFx.Data d = new FraudFx.Data();
        ModuleResult r = guard.check(new SignatureRegionModule(ai, validator).run(FraudFx.CHEQUE, d));
        assertThat(r.status()).isEqualTo(ModuleStatus.INCONCLUSIVE);
        assertThat(r.reasonCode()).isEqualTo("SIGNATURE_COMPARISON_NOT_PERFORMED");
        assertThat(r.findings()).extracting(Finding::code).containsExactly("SIGNATURE_COMPARISON_NOT_PERFORMED");
        assertThat(r.findings()).noneMatch(f -> f.tier() == Tier.SUSPICIOUS_INDICATOR || f.tier() == Tier.VERIFIED_FINDING);
        assertThat(r.measurements()).containsEntry("located", true).containsEntry("qualityUsable", true).containsKeys("region", "qualityFlags", "qualityMeasures");
        assertThat(r.measurements().toString().toLowerCase()).doesNotContain("similar", "match", "genuine", "score");
        assertThat(ai.lastBoxes).isEqualTo("[{\"page\":1,\"bbox\":[10, 10, 100, 40]}]"); // boxes only; no recognised text is sent
    }

    @Test
    void signatureNotLocatedIsReportedAsSuch() {
        FraudFx.Ai ai = new FraudFx.Ai();
        ai.signature = FraudFx.SIGNATURE_NOT_LOCATED;
        ModuleResult r = new SignatureRegionModule(ai, validator).run(FraudFx.CHEQUE, new FraudFx.Data());
        assertThat(codes(r)).contains("SIGNATURE_REGION_NOT_LOCATED", "SIGNATURE_COMPARISON_NOT_PERFORMED");
        assertThat(r.measurements()).containsEntry("located", false);
    }

    // ---- AI response validator: unknown keys and verdicts are refused ----------------------------------------------------
    private void rejectsIntegrity(String json) {
        assertThatThrownBy(() -> validator.integrity(json)).isInstanceOf(FraudAiException.class).hasMessage("AI_RESPONSE_INVALID");
    }

    private void rejectsSignature(String json) {
        assertThatThrownBy(() -> validator.signature(json)).isInstanceOf(FraudAiException.class).hasMessage("AI_RESPONSE_INVALID");
    }

    @Test
    void theValidatorRefusesVerdictsProbabilitiesAndUnknownCodes() {
        validator.integrity(FraudFx.INTEGRITY_WITH_STRONG_INDICATOR);
        rejectsIntegrity("not json");
        rejectsIntegrity(FraudFx.INTEGRITY_CLEAN.replace("{\"applicable\"", "{\"fraudProbability\":0.9,\"applicable\""));
        rejectsIntegrity(FraudFx.INTEGRITY_WITH_STRONG_INDICATOR.replace("NOISE_LEVEL_INCONSISTENCY", "FORGED_REGION"));
        rejectsIntegrity(FraudFx.INTEGRITY_WITH_STRONG_INDICATOR.replace("SOFTWARE_TAG_PRESENT", "SIGNATURE_MISMATCH"));
        rejectsIntegrity(FraudFx.INTEGRITY_WITH_STRONG_INDICATOR.replace("\"STRONG\"", "0.97"));
        rejectsIntegrity(FraudFx.INTEGRITY_WITH_STRONG_INDICATOR.replace("[10,20,100,200]", "[10,20,100]"));
        rejectsIntegrity(FraudFx.INTEGRITY_WITH_STRONG_INDICATOR.replace("\"blocks\":9", "\"blocks\":{\"nested\":1}"));
    }

    @Test
    void theSignatureValidatorRefusesAnyComparison() {
        validator.signature(FraudFx.SIGNATURE_LOCATED);
        validator.signature(FraudFx.SIGNATURE_NOT_LOCATED);
        rejectsSignature(FraudFx.SIGNATURE_LOCATED.replace("\"comparisonPerformed\":false", "\"comparisonPerformed\":true"));
        rejectsSignature(FraudFx.SIGNATURE_LOCATED.replace("{\"located\"", "{\"similarity\":0.8,\"located\""));
        rejectsSignature(FraudFx.SIGNATURE_LOCATED.replace("\"measures\":{", "\"measures\":{\"matchScore\":\"high\","));
        rejectsSignature(FraudFx.SIGNATURE_NOT_LOCATED.replace("\"region\":null", "\"region\":{\"page\":1,\"bbox\":[1,2,3,4]}"));
    }
}
