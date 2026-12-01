package com.massmutual.cheque.fraud;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The tiers are enforced per module; a rewrite only ever touches that module's own findings. */
class FraudEvidenceGuardTest {
    private final FraudEvidenceGuard guard = new FraudEvidenceGuard(FraudFx.all());
    private static final List<Basis> EV = List.of(new Basis("x", Basis.INTERNAL_RECORD));

    private static ModuleResult mod(FraudModule m, Finding... f) {
        return new ModuleResult(m, ModuleStatus.COMPLETED, null, List.of(f), List.of(), Map.of(), 0);
    }

    private static Finding ind(FraudModule m, String code, Strength s, Map<String, Object> detail) {
        return Finding.indicator(m, code, s, EV, List.of(), List.of(), detail);
    }

    private static final Map<String, Object> CMP = Map.of("comparedWith", "the rest of the same page");

    @Test
    void aWellFormedIndicatorAndFactPassThroughUntouched() {
        ModuleResult r = mod(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, "ACCOUNT_BURST", Strength.MODERATE, CMP));
        assertThat(guard.check(r)).isEqualTo(r);
        ModuleResult d = mod(FraudModule.DUPLICATE, Finding.fact(FraudModule.DUPLICATE, "M5_DUPLICATE_FILE_SHA256", EV, List.of(), Map.of()));
        assertThat(guard.check(d)).isEqualTo(d);
    }

    @Test
    void onlyDeterministicFactsMayBeVerified() {
        ModuleResult r = guard.check(mod(FraudModule.TAMPERING, Finding.fact(FraudModule.TAMPERING, "NOISE_LEVEL_INCONSISTENCY", EV, List.of(), Map.of())));
        assertThat(r.findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
        assertThat(r.limitations()).anyMatch(l -> l.startsWith(FraudEvidenceGuard.REWRITTEN));
    }

    @Test
    void indicatorNeedsAnAllowedCodeAStrengthAndAStatedComparison() {
        assertThat(guard.check(mod(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, "SOMETHING_ELSE", Strength.WEAK, CMP))).findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
        assertThat(guard.check(mod(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, "ACCOUNT_BURST", null, CMP))).findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
        assertThat(guard.check(mod(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, "ACCOUNT_BURST", Strength.WEAK, Map.of()))).findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
        assertThat(guard.check(mod(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, "ACCOUNT_BURST", Strength.WEAK, Map.of("comparedWith", " ")))).findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
    }

    @Test
    void imageIntegrityIndicatorsAreCappedAtTheConfiguredStrength() {
        ModuleResult r = guard.check(mod(FraudModule.TAMPERING, ind(FraudModule.TAMPERING, "NOISE_LEVEL_INCONSISTENCY", Strength.STRONG, CMP)));
        assertThat(r.findings().get(0).tier()).isEqualTo(Tier.SUSPICIOUS_INDICATOR);
        assertThat(r.findings().get(0).strength()).isEqualTo(Strength.WEAK); // capped, not dropped
    }

    @Test
    void signatureAndDuplicateModulesCanNeverRaiseAnIndicator() {
        for (FraudModule m : List.of(FraudModule.SIGNATURE, FraudModule.DUPLICATE)) {
            ModuleResult r = guard.check(mod(m, ind(m, "ACCOUNT_BURST", Strength.STRONG, CMP), ind(m, "NOISE_LEVEL_INCONSISTENCY", Strength.STRONG, CMP)));
            assertThat(r.findings()).allSatisfy(f -> assertThat(f.tier()).isEqualTo(Tier.INCONCLUSIVE));
        }
    }

    @Test
    void inconclusiveCarriesNoStrength_andNoAssessedModuleCarriesFindings() {
        Finding bad = new Finding(FraudModule.SIGNATURE, Tier.INCONCLUSIVE, "X", Strength.STRONG, EV, List.of(), List.of(), Map.of());
        assertThat(guard.check(mod(FraudModule.SIGNATURE, bad)).findings().get(0).strength()).isNull();
        ModuleResult off = new ModuleResult(FraudModule.PATTERNS, ModuleStatus.NOT_ASSESSED, "MODULE_DISABLED", List.of(ind(FraudModule.PATTERNS, "ACCOUNT_BURST", Strength.WEAK, CMP)), List.of(), Map.of(), 0);
        assertThat(guard.check(off).findings()).isEmpty();
    }

    @Test
    void conclusionWordingIsRejected() {
        for (String word : List.of("CONFIRMED_FRAUD", "FORGED_SIGNATURE", "TAMPERED_IMAGE", "PROOF_OF_ALTERATION", "REJECT_CHEQUE")) {
            ModuleResult r = guard.check(mod(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, word, Strength.STRONG, CMP)));
            assertThat(r.findings().get(0).tier()).as(word).isEqualTo(Tier.INCONCLUSIVE);
        }
        ModuleResult detail = guard.check(mod(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, "ACCOUNT_BURST", Strength.WEAK, Map.of("comparedWith", "x", "note", "this is fraud"))));
        assertThat(detail.findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
    }

    @Test
    void aFindingFromAnotherModuleIsNotAccepted() {
        ModuleResult r = guard.check(mod(FraudModule.PATTERNS, ind(FraudModule.TAMPERING, "NOISE_LEVEL_INCONSISTENCY", Strength.WEAK, CMP)));
        assertThat(r.findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
        assertThat(r.findings().get(0).module()).isEqualTo(FraudModule.PATTERNS);
    }
}
