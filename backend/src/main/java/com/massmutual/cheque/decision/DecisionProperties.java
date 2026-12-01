package com.massmutual.cheque.decision;

import com.massmutual.cheque.decision.DecisionModel.Policy;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * M8 configuration. EVERYTHING ships conservative: the engine is disabled, no approval policy is confirmed and no rule may map to REJECT. These are business
 * decisions for MassMutual (design B-1 to B-5), not code. Absent values fall back to the same conservative defaults.
 */
@ConfigurationProperties(prefix = "app.decision")
public record DecisionProperties(boolean enabled, String policyVersion, boolean approvalPolicyConfirmed, Map<String, String> criticalRuleMapping,
        List<String> requiredConfirmations, List<String> requiredFraudModules) {

    public DecisionProperties {
        policyVersion = policyVersion == null || policyVersion.isBlank() ? "m8.policy.b1-b5-defaults" : policyVersion;
        criticalRuleMapping = criticalRuleMapping == null ? Map.of() : Map.copyOf(criticalRuleMapping);
        for (String v : criticalRuleMapping.values()) {
            if (!"MANUAL_REVIEW".equals(v)) throw new IllegalArgumentException("app.decision.critical-rule-mapping accepts only MANUAL_REVIEW: rejection recommendations are not approved (B-3, B-5)");
        }
        requiredConfirmations = requiredConfirmations == null ? List.of("ACCOUNT_NUMBER", "PAYEE_NAME", "CHEQUE_DATE", "AMOUNT") : List.copyOf(requiredConfirmations);
        requiredFraudModules = requiredFraudModules == null ? List.of() : List.copyOf(requiredFraudModules);
    }

    public Policy policy() {
        return new Policy(policyVersion, approvalPolicyConfirmed, requiredConfirmations, Set.copyOf(requiredFraudModules));
    }
}
