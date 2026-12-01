package com.massmutual.cheque.fraud;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Transparent review-priority band (approved F-11). A triage aid for a person: NOT a probability, NOT a fraud score, NOT a decision.
 * ELEVATED: at least one MODERATE-or-stronger indicator. HIGH: independent support - MODERATE-or-stronger indicators from at least two
 * different modules, or one STRONG indicator from a PATTERNS/DUPLICATE module plus a verified fact from another module.
 * A single image-integrity or signature indicator can never exceed ELEVATED. INCONCLUSIVE and NOT_ASSESSED never change the band.
 */
@Component
public class PriorityCalculator {

    public record Outcome(ReviewPriority priority, List<Map<String, Object>> contributions) {}

    /** Modules whose single indicator can never reach HIGH through the STRONG-plus-fact route (ANOMALY: a statistic over a small own-record baseline). */
    private static final Set<FraudModule> IMAGE_OR_SIGNATURE = Set.of(FraudModule.TAMPERING, FraudModule.SIGNATURE, FraudModule.ANOMALY);

    public Outcome calculate(List<ModuleResult> results) {
        List<Finding> all = results.stream().flatMap(r -> r.findings().stream()).toList();
        List<Finding> indicators = all.stream().filter(f -> f.tier() == Tier.SUSPICIOUS_INDICATOR).toList();
        List<Map<String, Object>> contributions = new ArrayList<>();
        for (Finding f : indicators) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("module", f.module().name());
            c.put("code", f.code());
            c.put("strength", f.strength().name());
            c.put("points", f.strength().ordinal() + 1); // display only: WEAK 1, MODERATE 2, STRONG 3
            contributions.add(c);
        }
        List<Finding> moderatePlus = indicators.stream().filter(f -> f.strength().compareTo(Strength.MODERATE) >= 0).toList();
        if (moderatePlus.isEmpty()) return new Outcome(ReviewPriority.NONE_RAISED, contributions);

        Set<FraudModule> modules = moderatePlus.stream().map(Finding::module).collect(Collectors.toSet());
        boolean twoModules = modules.size() >= 2;
        boolean strongPlusFact = moderatePlus.stream().anyMatch(i -> i.strength() == Strength.STRONG && !IMAGE_OR_SIGNATURE.contains(i.module())
                && all.stream().anyMatch(f -> f.tier() == Tier.VERIFIED_FINDING && f.module() != i.module()));
        return new Outcome(twoModules || strongPlusFact ? ReviewPriority.HIGH : ReviewPriority.ELEVATED, contributions);
    }
}
