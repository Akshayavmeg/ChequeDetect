package com.massmutual.cheque.fraud;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** F-11: bands are investigation-priority labels. A single image-integrity or signature indicator never exceeds ELEVATED. */
class PriorityCalculatorTest {
    private final PriorityCalculator calc = new PriorityCalculator();
    private static final List<Basis> EV = List.of(new Basis("x", Basis.INTERNAL_RECORD));

    private static ModuleResult res(FraudModule m, Finding... f) {
        return new ModuleResult(m, ModuleStatus.COMPLETED, null, List.of(f), List.of(), Map.of(), 0);
    }

    private static Finding ind(FraudModule m, Strength s) {
        return Finding.indicator(m, "X", s, EV, List.of(), List.of(), Map.of("comparedWith", "y"));
    }

    private static Finding fact(FraudModule m) { return Finding.fact(m, "M5_DUPLICATE_FILE_SHA256", EV, List.of(), Map.of()); }

    private ReviewPriority band(ModuleResult... r) { return calc.calculate(List.of(r)).priority(); }

    @Test
    void nothingOrOnlyWeakIndicatorsRaiseNothing_butAreListed() {
        assertThat(band()).isEqualTo(ReviewPriority.NONE_RAISED);
        PriorityCalculator.Outcome o = calc.calculate(List.of(res(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, Strength.WEAK), ind(FraudModule.PATTERNS, Strength.WEAK))));
        assertThat(o.priority()).isEqualTo(ReviewPriority.NONE_RAISED);
        assertThat(o.contributions()).hasSize(2).allSatisfy(c -> assertThat(c).containsEntry("strength", "WEAK").containsEntry("points", 1));
    }

    @Test
    void oneModerateIndicatorIsElevated() {
        assertThat(band(res(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, Strength.MODERATE)))).isEqualTo(ReviewPriority.ELEVATED);
    }

    @Test
    void aSingleImageIntegrityOrSignatureIndicatorNeverExceedsElevated_whateverItsStrength() {
        assertThat(band(res(FraudModule.TAMPERING, ind(FraudModule.TAMPERING, Strength.STRONG)))).isEqualTo(ReviewPriority.ELEVATED);
        assertThat(band(res(FraudModule.SIGNATURE, ind(FraudModule.SIGNATURE, Strength.STRONG)))).isEqualTo(ReviewPriority.ELEVATED);
        // not even with a verified fact from another module
        assertThat(band(res(FraudModule.TAMPERING, ind(FraudModule.TAMPERING, Strength.STRONG)), res(FraudModule.DUPLICATE, fact(FraudModule.DUPLICATE)))).isEqualTo(ReviewPriority.ELEVATED);
        assertThat(band(res(FraudModule.SIGNATURE, ind(FraudModule.SIGNATURE, Strength.STRONG)), res(FraudModule.DUPLICATE, fact(FraudModule.DUPLICATE)))).isEqualTo(ReviewPriority.ELEVATED);
    }

    @Test
    void highNeedsIndependentSupportFromTwoModules() {
        assertThat(band(res(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, Strength.MODERATE)), res(FraudModule.TAMPERING, ind(FraudModule.TAMPERING, Strength.MODERATE)))).isEqualTo(ReviewPriority.HIGH);
        assertThat(band(res(FraudModule.TAMPERING, ind(FraudModule.TAMPERING, Strength.MODERATE)), res(FraudModule.SIGNATURE, ind(FraudModule.SIGNATURE, Strength.MODERATE)))).isEqualTo(ReviewPriority.HIGH);
        // a weak indicator in a second module is not independent support
        assertThat(band(res(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, Strength.MODERATE)), res(FraudModule.TAMPERING, ind(FraudModule.TAMPERING, Strength.WEAK)))).isEqualTo(ReviewPriority.ELEVATED);
        // two indicators from the SAME module are not independent either
        assertThat(band(res(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, Strength.MODERATE), ind(FraudModule.PATTERNS, Strength.STRONG)))).isEqualTo(ReviewPriority.ELEVATED);
    }

    @Test
    void aStrongPatternIndicatorPlusAVerifiedFactFromAnotherModuleIsHigh() {
        assertThat(band(res(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, Strength.STRONG)), res(FraudModule.DUPLICATE, fact(FraudModule.DUPLICATE)))).isEqualTo(ReviewPriority.HIGH);
        assertThat(band(res(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, Strength.MODERATE)), res(FraudModule.DUPLICATE, fact(FraudModule.DUPLICATE)))).isEqualTo(ReviewPriority.ELEVATED);
    }

    @Test
    void aVerifiedFactAloneAndInconclusiveOrUnassessedModulesNeverChangeTheBand() {
        assertThat(band(res(FraudModule.DUPLICATE, fact(FraudModule.DUPLICATE)))).isEqualTo(ReviewPriority.NONE_RAISED);
        ModuleResult inc = res(FraudModule.SIGNATURE, Finding.inconclusive(FraudModule.SIGNATURE, "SIGNATURE_COMPARISON_NOT_PERFORMED", EV, Map.of()));
        ModuleResult off = ModuleResult.notAssessed(FraudModule.TAMPERING, "MODULE_DISABLED");
        assertThat(band(inc, off)).isEqualTo(ReviewPriority.NONE_RAISED);
        ModuleResult m = res(FraudModule.PATTERNS, ind(FraudModule.PATTERNS, Strength.MODERATE));
        assertThat(band(m, inc, off)).isEqualTo(band(m));
    }

    @Test
    void theBandVocabularyHasNoDecisionOrScoreWords() {
        assertThat(ReviewPriority.values()).extracting(Enum::name).containsExactly("NONE_RAISED", "ELEVATED", "HIGH");
    }
}
