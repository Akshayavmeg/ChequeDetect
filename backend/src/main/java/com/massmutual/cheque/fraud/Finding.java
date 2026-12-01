package com.massmutual.cheque.fraud;

import java.util.List;
import java.util.Map;

/**
 * One piece of evidence. Indicators must say what they were compared with (detail.comparedWith). Statements are codes that
 * the UI maps to plain language; nothing here concludes that fraud happened.
 */
public record Finding(
        FraudModule module,
        Tier tier,
        String code,
        Strength strength,
        List<Basis> evidence,
        List<Region> regions,
        List<FraudRef> references,
        Map<String, Object> detail) {

    public Finding {
        evidence = List.copyOf(evidence);
        regions = List.copyOf(regions);
        references = List.copyOf(references);
        detail = Map.copyOf(detail);
    }

    public static Finding fact(FraudModule m, String code, List<Basis> ev, List<FraudRef> refs, Map<String, Object> detail) {
        return new Finding(m, Tier.VERIFIED_FINDING, code, null, ev, List.of(), refs, detail);
    }

    public static Finding indicator(FraudModule m, String code, Strength s, List<Basis> ev, List<Region> regions, List<FraudRef> refs, Map<String, Object> detail) {
        return new Finding(m, Tier.SUSPICIOUS_INDICATOR, code, s, ev, regions, refs, detail);
    }

    public static Finding inconclusive(FraudModule m, String code, List<Basis> ev, Map<String, Object> detail) {
        return new Finding(m, Tier.INCONCLUSIVE, code, null, ev, List.of(), List.of(), detail);
    }
}
