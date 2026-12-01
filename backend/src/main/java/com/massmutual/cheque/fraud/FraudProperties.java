package com.massmutual.cheque.fraud;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * M6 configuration. EVERY module flag ships false: enabling a module needs evaluation evidence and explicit approval.
 * All thresholds below are unvalidated assumptions (no labelled data, no base rates exist).
 */
@ConfigurationProperties(prefix = "app.fraud")
public record FraudProperties(Map<String, Boolean> modules, Patterns patterns, Tampering tampering, int staleAfterSeconds) {

    public record Patterns(int burstWindowHours, int burstWeak, int burstModerate, int payeeReuseWeak, int payeeReuseModerate, int dateClusterWeak, int dateClusterModerate) {}

    /** maxStrength caps every image-integrity indicator (WEAK while unevaluated). */
    public record Tampering(String maxStrength) {}

    public boolean enabled(FraudModule m) { return modules != null && Boolean.TRUE.equals(modules.get(m.name())); }

    public Strength tamperingCap() { return Strength.valueOf(tampering.maxStrength()); }
}
