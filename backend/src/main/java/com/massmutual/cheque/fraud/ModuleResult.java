package com.massmutual.cheque.fraud;

import java.util.List;
import java.util.Map;

/** Result of ONE module. Independent of every other module's result. */
public record ModuleResult(
        FraudModule module,
        ModuleStatus status,
        String reasonCode,
        List<Finding> findings,
        List<String> limitations,
        Map<String, Object> measurements,
        long durationMs) {

    public ModuleResult {
        findings = List.copyOf(findings);
        limitations = List.copyOf(limitations);
        measurements = Map.copyOf(measurements);
    }

    public static ModuleResult notAssessed(FraudModule m, String reason) {
        return new ModuleResult(m, ModuleStatus.NOT_ASSESSED, reason, List.of(), List.of(), Map.of(), 0);
    }

    public static ModuleResult error(FraudModule m, String reason, long ms) {
        return new ModuleResult(m, ModuleStatus.ERROR, reason, List.of(), List.of(), Map.of(), ms);
    }

    public ModuleResult withDuration(long ms) { return new ModuleResult(module, status, reasonCode, findings, limitations, measurements, ms); }
}
