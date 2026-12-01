package com.massmutual.cheque.fraud;

import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Allow-list validation of AI fraud responses before they become findings. Unknown keys are rejected, so the AI service cannot smuggle in a
 * verdict, probability, similarity or comparison result: the signature response must say comparisonPerformed=false.
 */
@Component
public class FraudAiResponseValidator {

    static final Set<String> INTEGRITY_TOP = Set.of("applicable", "reasons", "facts", "indicators", "limitations", "pagesAnalysed");
    static final Set<String> SIGNATURE_TOP = Set.of("located", "region", "locatorSupport", "quality", "comparisonPerformed", "limitations");
    static final Set<String> AI_FACT_CODES = Set.of("SOFTWARE_TAG_PRESENT", "EDITOR_SOFTWARE_TAG", "PDF_MULTIPLE_REVISIONS");
    static final Set<String> STRENGTHS = Set.of("WEAK", "MODERATE", "STRONG");
    static final Pattern CODE = Pattern.compile("[A-Z0-9_]{1,80}");

    private final ObjectMapper mapper;

    public FraudAiResponseValidator(ObjectMapper mapper) { this.mapper = mapper; }

    public JsonNode integrity(String json) {
        try {
            JsonNode n = mapper.readTree(json);
            onlyKeys(n, INTEGRITY_TOP, true);
            check(n.get("applicable").isBoolean() && n.get("pagesAnalysed").isIntegralNumber() && n.get("pagesAnalysed").asInt() >= 0 && n.get("pagesAnalysed").asInt() <= 20);
            codes(n.get("reasons"), 30);
            codes(n.get("limitations"), 30);
            check(n.get("facts").isArray() && n.get("facts").size() <= 20);
            for (JsonNode f : n.get("facts")) {
                check(f.isObject() && AI_FACT_CODES.contains(f.get("code").asString()));
                scalars(f.get("detail"));
            }
            check(n.get("indicators").isArray() && n.get("indicators").size() <= 20);
            for (JsonNode i : n.get("indicators")) {
                check(i.isObject() && i.get("code").asString().matches("NOISE_LEVEL_INCONSISTENCY") && STRENGTHS.contains(i.get("strength").asString()));
                regions(i.get("regions"));
                scalars(i.get("detail"));
            }
            return n;
        } catch (FraudAiException e) {
            throw e;
        } catch (RuntimeException e) {
            throw invalid();
        }
    }

    public JsonNode signature(String json) {
        try {
            JsonNode n = mapper.readTree(json);
            onlyKeys(n, SIGNATURE_TOP, true);
            check(n.get("comparisonPerformed").isBoolean() && !n.get("comparisonPerformed").asBoolean()); // no comparison exists in M6
            check(n.get("located").isBoolean());
            codes(n.get("limitations"), 30);
            JsonNode region = n.get("region");
            if (n.get("located").asBoolean()) {
                regions(mapper.createArrayNode().add(region));
                check(Set.of("LOW", "MEDIUM", "HIGH").contains(n.get("locatorSupport").asString()));
                JsonNode q = n.get("quality");
                onlyKeys(q, Set.of("usable", "flags", "measures"), true);
                check(q.get("usable").isBoolean());
                codes(q.get("flags"), 20);
                for (String k : q.get("measures").propertyNames()) check(q.get("measures").get(k).isNumber() && k.matches("[A-Za-z]{1,30}"));
            } else {
                check(region.isNull() && n.get("quality").isNull());
            }
            return n;
        } catch (FraudAiException e) {
            throw e;
        } catch (RuntimeException e) {
            throw invalid();
        }
    }

    private void onlyKeys(JsonNode n, Set<String> allowed, boolean exact) {
        check(n.isObject());
        for (String k : n.propertyNames()) check(allowed.contains(k));
        if (exact) check(n.propertyNames().size() == allowed.size());
    }

    private void codes(JsonNode a, int max) {
        check(a.isArray() && a.size() <= max);
        for (JsonNode c : a) check(c.isString() && CODE.matcher(c.asString()).matches());
    }

    private void regions(JsonNode a) {
        check(a.isArray() && a.size() <= 50);
        for (JsonNode r : a) {
            check(r.isObject() && r.get("page").isIntegralNumber() && r.get("bbox").isArray() && r.get("bbox").size() == 4);
            for (JsonNode v : r.get("bbox")) check(v.isIntegralNumber() && v.asInt() >= 0 && v.asInt() <= 100_000);
        }
    }

    private void scalars(JsonNode d) {
        check(d.isObject() && d.size() <= 12);
        for (String k : d.propertyNames()) {
            JsonNode v = d.get(k);
            check(k.matches("[A-Za-z]{1,40}") && (v.isNumber() || v.isBoolean() || (v.isString() && v.asString().length() <= 80)));
        }
    }

    private static void check(boolean ok) {
        if (!ok) throw invalid();
    }

    private static FraudAiException invalid() { return new FraudAiException("AI_RESPONSE_INVALID"); }
}
