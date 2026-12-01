package com.massmutual.cheque.validation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

/** Runs the six rules independently. A rule that throws becomes ERROR for that rule only. Pure: no persistence. */
@Component
public class ValidationEngine {

    private final List<ValidationRule> rules;
    private final EvidenceGuard guard;

    public ValidationEngine(List<ValidationRule> rules, EvidenceGuard guard) {
        this.rules = rules.stream().sorted(Comparator.comparing(ValidationRule::id)).toList();
        this.guard = guard;
    }

    public List<ValidationRule> rules() { return rules; }

    public List<RuleResult> evaluate(ValidationContext ctx) {
        List<RuleResult> out = new ArrayList<>();
        for (ValidationRule rule : rules) {
            RuleResult r;
            try {
                r = guard.check(rule.evaluate(ctx), ctx);
            } catch (RuntimeException e) { // isolation: only this rule becomes ERROR
                r = RuleResult.error(rule.id());
            }
            out.add(r);
        }
        return List.copyOf(out);
    }
}
