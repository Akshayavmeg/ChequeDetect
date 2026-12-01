package com.massmutual.cheque.validation;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Validation configuration. No business policy is hard-coded in Java: the date policy and the
 * policy-confirmed flags (CRITICAL severity gates) come from here. ALL policyConfirmed flags ship as false.
 */
@ConfigurationProperties(prefix = "app.validation")
public record ValidationProperties(
        String timeZone,
        DatePolicy datePolicy,
        Map<String, Boolean> policyConfirmed,
        double minFieldConfidence,
        double payeeMatchThreshold,
        double payeePartialThreshold) {

    public record DatePolicy(String id, String jurisdiction, int validityMonths, boolean futureDatedAllowed, int toleranceDays) {}

    public boolean confirmed(RuleId rule) {
        return policyConfirmed != null && Boolean.TRUE.equals(policyConfirmed.get(rule.name()));
    }
}
