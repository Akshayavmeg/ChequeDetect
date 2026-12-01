package com.massmutual.cheque.validation;

import java.util.Set;

/** One independent validation rule. It never sees another rule's result. */
public interface ValidationRule {
    RuleId id();

    /** The inputs this rule depends on. Mutating any other input must not change its result (independence test). */
    Set<Input> requiredInputs();

    RuleResult evaluate(ValidationContext ctx);
}
