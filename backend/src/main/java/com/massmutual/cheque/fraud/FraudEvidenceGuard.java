package com.massmutual.cheque.fraud;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Enforces the evidence tiers on ONE module result (design section 4). It can only rewrite that module's own findings, never
 * another module's. A rewrite is a bug in the module: it is recorded as a limitation and tests fail if a normal path needs it.
 * Rules: only deterministic facts may be VERIFIED_FINDING; indicators need an allowed code, a strength within the module cap and a stated
 * comparison; signature and duplicate modules can never raise an indicator in M6; INCONCLUSIVE carries no strength; no fraud-conclusion wording.
 */
@Component
public class FraudEvidenceGuard {

    public static final String REWRITTEN = "GUARD_REWROTE_FINDING";

    static final Set<String> FACT_CODES = Set.of("M5_DUPLICATE_FILE_SHA256", "M5_DUPLICATE_CHEQUE_REFERENCE", "SOFTWARE_TAG_PRESENT", "EDITOR_SOFTWARE_TAG", "PDF_MULTIPLE_REVISIONS");
    static final Map<FraudModule, Set<String>> INDICATOR_CODES = Map.of(
            FraudModule.TAMPERING, Set.of("NOISE_LEVEL_INCONSISTENCY"),
            FraudModule.PATTERNS, Set.of("ACCOUNT_BURST", "PAYEE_REUSE_ACROSS_ACCOUNTS", "DATE_CLUSTER"),
            FraudModule.DUPLICATE, Set.of(), // near-duplicate is disabled: no indicator can exist
            FraudModule.SIGNATURE, Set.of(), // locate + quality only: no comparison, so no indicator can exist
            FraudModule.ANOMALY, Set.of("AMOUNT_HIGH_FOR_ACCOUNT", "AMOUNT_LOW_FOR_ACCOUNT", "AMOUNT_STEP_CHANGE", "CHEQUE_FREQUENCY_BURST", "NEW_PAYEE_FOR_ACCOUNT"));
    private static final List<String> FORBIDDEN = List.of("FRAUD", "FORG", "TAMPERED", "PROOF", "GUILTY", "APPROVE", "REJECT");

    private final FraudProperties props;

    public FraudEvidenceGuard(FraudProperties props) { this.props = props; }

    public ModuleResult check(ModuleResult r) {
        if (r.status() == ModuleStatus.NOT_ASSESSED || r.status() == ModuleStatus.ERROR) {
            return r.findings().isEmpty() ? r : new ModuleResult(r.module(), r.status(), r.reasonCode(), List.of(), r.limitations(), r.measurements(), r.durationMs());
        }
        List<Finding> out = new ArrayList<>();
        int rewritten = 0;
        for (Finding f : r.findings()) {
            Finding g = fix(r.module(), f);
            if (!g.equals(f)) rewritten++;
            out.add(g);
        }
        List<String> limits = new ArrayList<>(r.limitations());
        if (rewritten > 0) limits.add(REWRITTEN + ":" + rewritten);
        return new ModuleResult(r.module(), r.status(), r.reasonCode(), out, limits, r.measurements(), r.durationMs());
    }

    private Finding fix(FraudModule module, Finding f) {
        if (f.module() != module || wording(f)) return demote(module, f, "GUARD_REJECTED");
        return switch (f.tier()) {
            case VERIFIED_FINDING -> FACT_CODES.contains(f.code()) && f.strength() == null ? f : demote(module, f, "NOT_A_DETERMINISTIC_FACT");
            case INCONCLUSIVE -> f.strength() == null ? f : new Finding(module, Tier.INCONCLUSIVE, f.code(), null, f.evidence(), f.regions(), f.references(), f.detail());
            case SUSPICIOUS_INDICATOR -> indicator(module, f);
        };
    }

    private Finding indicator(FraudModule module, Finding f) {
        if (!INDICATOR_CODES.getOrDefault(module, Set.of()).contains(f.code())) return demote(module, f, "INDICATOR_NOT_ALLOWED");
        if (f.strength() == null) return demote(module, f, "NO_STRENGTH");
        Object cmp = f.detail().get("comparedWith");
        if (!(cmp instanceof String s) || s.isBlank()) return demote(module, f, "NO_STATED_COMPARISON"); // "differs from X" must name X
        // image-integrity indicators follow the configured cap; anomaly indicators can never be STRONG (statistics on a small own-record baseline)
        Strength cap = module == FraudModule.TAMPERING ? props.tamperingCap() : module == FraudModule.ANOMALY ? Strength.MODERATE : Strength.STRONG;
        Strength use = f.strength().compareTo(cap) > 0 ? cap : f.strength();
        return use == f.strength() ? f : new Finding(module, f.tier(), f.code(), use, f.evidence(), f.regions(), f.references(), f.detail());
    }

    private static Finding demote(FraudModule module, Finding f, String why) {
        return new Finding(module, Tier.INCONCLUSIVE, f.code(), null, f.evidence(), f.regions(), f.references(), Map.of("guard", why));
    }

    private static boolean wording(Finding f) {
        String text = (f.code() + " " + f.detail()).toUpperCase(Locale.ROOT);
        return FORBIDDEN.stream().anyMatch(text::contains);
    }
}
