package com.massmutual.cheque.validation;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Enforces the uniform principles (design 3.4) on ONE rule result at a time. It reads only that result and the shared
 * read-only context, holds no state, and can only rewrite that rule's own result. A rule that needs rewriting is a bug:
 * the rewrite adds GUARD_DOWNGRADED and tests fail if any rule needs it on a normal path.
 */
@Component
public class EvidenceGuard {

    public static final String DOWNGRADED = "GUARD_DOWNGRADED";
    private static final Set<EvidenceSource> TRUSTED_REFERENCE = EnumSet.of(
            EvidenceSource.AUTHORITATIVE_DATA, EvidenceSource.INTERNAL_RECORD, EvidenceSource.SYSTEM_CLOCK_CONFIG,
            EvidenceSource.OPERATOR_PROVIDED, EvidenceSource.OPERATOR_CONFIRMED);

    public RuleResult check(RuleResult r, ValidationContext ctx) {
        RuleResult out = r;
        boolean changed = false;

        // P2: a PASS/FAIL cannot rest on this rule's own unqualified input
        if ((out.outcome() == Outcome.PASS || out.outcome() == Outcome.FAIL) && out.evidence().stream().anyMatch(Evidence::unqualifiedInput)) {
            out = inconclusive(out);
            changed = true;
        }
        // P3: a FAIL needs a trusted, non-OCR comparison reference
        if (out.outcome() == Outcome.FAIL
                && out.evidence().stream().noneMatch(e -> e.role() == EvidenceRole.REFERENCE && TRUSTED_REFERENCE.contains(e.source()))) {
            out = inconclusive(out);
            changed = true;
        }
        // P4: severity ladder. FAIL is at least WARNING and CRITICAL only when allowed; everything else is INFO.
        Severity sev = out.severity();
        if (out.outcome() == Outcome.FAIL) {
            boolean banking = out.evidence().stream().anyMatch(e -> e.source() == EvidenceSource.AUTHORITATIVE_DATA);
            Severity allowed = ctx.failSeverity(out.rule(), banking);
            if (sev == Severity.INFO || (sev == Severity.CRITICAL && allowed != Severity.CRITICAL)) sev = Severity.WARNING;
        } else {
            sev = Severity.INFO;
        }
        // P5: manual review
        boolean review = out.manualReview();
        if (out.outcome() == Outcome.FAIL || out.outcome() == Outcome.INCONCLUSIVE || out.outcome() == Outcome.ERROR) review = true;
        if (out.evidence().stream().anyMatch(Evidence::reliabilityFlagged)) review = true;
        if (sev != out.severity() || review != out.manualReview()) {
            out = new RuleResult(out.rule(), out.outcome(), sev, out.codes(), review, out.evidence(), out.policy(), out.references(), out.detail());
            changed = true;
        }
        return changed ? out.withCode(DOWNGRADED) : out;
    }

    private static RuleResult inconclusive(RuleResult o) {
        return new RuleResult(o.rule(), Outcome.INCONCLUSIVE, Severity.INFO, o.codes(), true, o.evidence(), o.policy(), List.of(), o.detail());
    }
}
