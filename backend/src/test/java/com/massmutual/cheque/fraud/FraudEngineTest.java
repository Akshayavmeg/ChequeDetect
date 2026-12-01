package com.massmutual.cheque.fraud;

import static org.assertj.core.api.Assertions.assertThat;

import com.massmutual.cheque.fraud.module.DuplicateImportModule;
import com.massmutual.cheque.fraud.module.FraudModuleRunner;
import com.massmutual.cheque.fraud.module.PatternsModule;
import com.massmutual.cheque.fraud.module.SignatureRegionModule;
import com.massmutual.cheque.fraud.module.TamperingModule;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Independence, flags and aggregation across the four modules. */
class FraudEngineTest {
    private final FraudAiResponseValidator validator = new FraudAiResponseValidator(JsonMapper.builder().build());

    private FraudEngine engine(FraudProperties p, FraudFx.Ai ai, FraudModuleRunner... overrides) {
        List<FraudModuleRunner> list = new java.util.ArrayList<>(List.of(new DuplicateImportModule(), new PatternsModule(p), new TamperingModule(ai, validator), new SignatureRegionModule(ai, validator)));
        for (FraudModuleRunner o : overrides) {
            list.removeIf(m -> m.id() == o.id());
            list.add(o);
        }
        return new FraudEngine(list, p, new FraudEvidenceGuard(p));
    }

    private FraudFx.Data data() {
        FraudFx.Data d = new FraudFx.Data();
        d.m5 = FraudFx.Data.snapshot("ACC1", new FraudData.DuplicateRef(FraudFx.OTHER.toString(), "FILE_SHA256"));
        d.confirmed.put("PAYEE_NAME", "Test Payee");
        d.burst = 10;
        return d;
    }

    private static Map<FraudModule, ModuleResult> byModule(List<ModuleResult> l) {
        Map<FraudModule, ModuleResult> m = new java.util.EnumMap<>(FraudModule.class);
        l.forEach(r -> m.put(r.module(), r));
        return m;
    }

    @Test
    void everyModuleDisabled_isNotAssessed_andNothingTouchesTheImageOrTheAiService() {
        FraudFx.Ai ai = new FraudFx.Ai();
        FraudFx.Data d = data();
        List<ModuleResult> r = engine(FraudFx.props(), ai).run(FraudFx.CHEQUE, d);
        assertThat(r).hasSize(5).allSatisfy(m -> {
            assertThat(m.status()).isEqualTo(ModuleStatus.NOT_ASSESSED);
            assertThat(m.reasonCode()).isEqualTo("MODULE_DISABLED");
            assertThat(m.findings()).isEmpty();
        });
        assertThat(ai.integrityCalls + ai.signatureCalls).isZero();
        assertThat(d.calls).isEmpty(); // the stored file was never read
        assertThat(new PriorityCalculator().calculate(r).priority()).isEqualTo(ReviewPriority.NONE_RAISED);
    }

    @Test
    void onlyEnabledModulesRun_eachIndependently() {
        FraudFx.Ai ai = new FraudFx.Ai();
        Map<FraudModule, ModuleResult> r = byModule(engine(FraudFx.props(false, true, false, true), ai).run(FraudFx.CHEQUE, data()));
        assertThat(r.get(FraudModule.DUPLICATE).status()).isEqualTo(ModuleStatus.COMPLETED);
        assertThat(r.get(FraudModule.PATTERNS).status()).isEqualTo(ModuleStatus.COMPLETED);
        assertThat(r.get(FraudModule.TAMPERING).status()).isEqualTo(ModuleStatus.NOT_ASSESSED);
        assertThat(r.get(FraudModule.SIGNATURE).status()).isEqualTo(ModuleStatus.NOT_ASSESSED);
        assertThat(ai.integrityCalls + ai.signatureCalls).isZero();
    }

    @Test
    void anAiOutageMakesOnlyTheImageModulesInconclusive_theOthersKeepTheirResults() {
        FraudFx.Ai ai = new FraudFx.Ai();
        ai.failure = new FraudAiException("AI_SERVICE_UNAVAILABLE");
        Map<FraudModule, ModuleResult> r = byModule(engine(FraudFx.all(), ai).run(FraudFx.CHEQUE, data()));
        assertThat(r.get(FraudModule.TAMPERING).status()).isEqualTo(ModuleStatus.INCONCLUSIVE);
        assertThat(r.get(FraudModule.TAMPERING).reasonCode()).isEqualTo("AI_SERVICE_UNAVAILABLE");
        assertThat(r.get(FraudModule.SIGNATURE).status()).isEqualTo(ModuleStatus.INCONCLUSIVE);
        Map<FraudModule, ModuleResult> healthy = byModule(engine(FraudFx.all(), new FraudFx.Ai()).run(FraudFx.CHEQUE, data()));
        assertThat(r.get(FraudModule.PATTERNS)).isEqualTo(healthy.get(FraudModule.PATTERNS).withDuration(r.get(FraudModule.PATTERNS).durationMs()));
        assertThat(r.get(FraudModule.DUPLICATE).findings()).isEqualTo(healthy.get(FraudModule.DUPLICATE).findings());
    }

    @Test
    void aCrashingModuleBecomesErrorForThatModuleOnly() {
        FraudModuleRunner boom = new FraudModuleRunner() {
            @Override public FraudModule id() { return FraudModule.PATTERNS; }
            @Override public String version() { return "boom"; }
            @Override public ModuleResult run(UUID chequeId, FraudData data) { throw new IllegalStateException("boom"); }
        };
        Map<FraudModule, ModuleResult> r = byModule(engine(FraudFx.all(), new FraudFx.Ai(), boom).run(FraudFx.CHEQUE, data()));
        assertThat(r.get(FraudModule.PATTERNS).status()).isEqualTo(ModuleStatus.ERROR);
        assertThat(r.get(FraudModule.PATTERNS).findings()).isEmpty();
        assertThat(r.get(FraudModule.DUPLICATE).status()).isEqualTo(ModuleStatus.COMPLETED);
        assertThat(r.get(FraudModule.TAMPERING).status()).isEqualTo(ModuleStatus.COMPLETED);
    }

    @Test
    void aWeakImageIndicatorPlusAModeratePatternIsNotHighBecauseTheImageIndicatorIsCapped() {
        // the AI reports STRONG; the cap makes it WEAK, so it cannot support HIGH. Pattern burst >=10 gives MODERATE -> ELEVATED only.
        List<ModuleResult> r = engine(FraudFx.all(), new FraudFx.Ai()).run(FraudFx.CHEQUE, data());
        assertThat(r.stream().flatMap(m -> m.findings().stream()).filter(f -> f.module() == FraudModule.TAMPERING && f.tier() == Tier.SUSPICIOUS_INDICATOR))
                .allSatisfy(f -> assertThat(f.strength()).isEqualTo(Strength.WEAK));
        assertThat(new PriorityCalculator().calculate(r).priority()).isEqualTo(ReviewPriority.ELEVATED);
    }

    @Test
    void noGuardRewriteIsNeededOnNormalPaths() {
        List<ModuleResult> r = engine(FraudFx.all(), new FraudFx.Ai()).run(FraudFx.CHEQUE, data());
        // the AI's STRONG is capped by design (one rewrite note on TAMPERING); every other module is clean
        for (ModuleResult m : r) {
            if (m.module() == FraudModule.TAMPERING) continue;
            assertThat(m.limitations()).as(m.module().name()).noneMatch(l -> l.startsWith(FraudEvidenceGuard.REWRITTEN));
        }
    }

    @Test
    void signatureModuleNeverProducesAnIndicatorEvenIfEverythingIsEnabled() {
        List<ModuleResult> r = engine(FraudFx.all(), new FraudFx.Ai()).run(FraudFx.CHEQUE, data());
        assertThat(r.stream().filter(m -> m.module() == FraudModule.SIGNATURE).flatMap(m -> m.findings().stream())).noneMatch(f -> f.tier() != Tier.INCONCLUSIVE);
    }
}
