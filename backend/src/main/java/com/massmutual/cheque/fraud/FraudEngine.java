package com.massmutual.cheque.fraud;

import com.massmutual.cheque.fraud.module.FraudModuleRunner;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Runs the four modules independently. Disabled module = NOT_ASSESSED. An AI-service failure makes only that module INCONCLUSIVE;
 * any other failure makes only that module ERROR. Each result passes through the evidence guard on its own. No module sees another's result.
 */
@Component
public class FraudEngine {

    private final Map<FraudModule, FraudModuleRunner> runners = new EnumMap<>(FraudModule.class);
    private final FraudProperties props;
    private final FraudEvidenceGuard guard;

    public FraudEngine(List<FraudModuleRunner> modules, FraudProperties props, FraudEvidenceGuard guard) {
        modules.forEach(m -> runners.put(m.id(), m));
        this.props = props;
        this.guard = guard;
    }

    /** Null for a module that has no implementation yet (ANOMALY in M7 Stage 2). */
    public String version(FraudModule m) {
        FraudModuleRunner r = runners.get(m);
        return r == null ? null : r.version();
    }

    public List<ModuleResult> run(UUID chequeId, FraudData data) {
        List<ModuleResult> out = new ArrayList<>();
        for (FraudModule m : FraudModule.values()) {
            ModuleResult r;
            long t0 = System.nanoTime();
            FraudModuleRunner runner = runners.get(m);
            if (!props.enabled(m)) {
                r = ModuleResult.notAssessed(m, "MODULE_DISABLED");
            } else if (runner == null) { // enabled in configuration but not built yet: say so instead of pretending to assess
                r = ModuleResult.notAssessed(m, "MODULE_NOT_IMPLEMENTED");
            } else {
                try {
                    r = guard.check(runner.run(chequeId, data).withDuration((System.nanoTime() - t0) / 1_000_000));
                } catch (FraudAiException e) {
                    r = new ModuleResult(m, ModuleStatus.INCONCLUSIVE, e.getCode(), List.of(Finding.inconclusive(m, e.getCode(), List.of(new Basis("aiService", Basis.CONFIGURATION)), Map.of())),
                            List.of(), Map.of(), (System.nanoTime() - t0) / 1_000_000);
                } catch (RuntimeException e) {
                    r = ModuleResult.error(m, "MODULE_ERROR", (System.nanoTime() - t0) / 1_000_000);
                }
            }
            out.add(r);
        }
        return List.copyOf(out);
    }
}
