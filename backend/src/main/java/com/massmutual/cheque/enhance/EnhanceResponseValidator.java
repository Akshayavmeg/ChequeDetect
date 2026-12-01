package com.massmutual.cheque.enhance;

import com.massmutual.cheque.ocr.OcrClientException;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Strict allow-list validation of the enhancement response before it is stored or shown: no decision-like key, the result must belong to the stored file, and scores stay in range. */
@Component
class EnhanceResponseValidator {
    static final String ARCHITECTURE = "ENHANCEMENT_V1";
    private static final Set<String> TOP = Set.of("architecture", "imageSha256", "pageCount", "processedPage", "imageSize", "generatedAt", "options", "variants", "sources", "paddleFields", "tesseract", "payee", "models", "processingMs");
    private static final Set<String> PAYEE = Set.of("decision", "reasons", "candidates", "thresholds", "scoring", "anchors", "excludedLines");
    private static final Set<String> DECISIONS = Set.of("RANKED", "NEEDS_MANUAL_REVIEW");
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern CODE = Pattern.compile("[A-Z_]{1,60}");
    private static final int MAX_CANDIDATES = 50, MAX_TEXT = 300;

    private final ObjectMapper mapper;

    EnhanceResponseValidator(ObjectMapper mapper) { this.mapper = mapper; }

    /** @return the parsed response @throws OcrClientException(AI_RESPONSE_INVALID) when anything is off */
    JsonNode validate(String json, String expectedSha256) {
        try {
            JsonNode n = mapper.readTree(json);
            check(n.isObject() && n.propertyNames().size() == TOP.size());
            for (String k : n.propertyNames()) check(TOP.contains(k));
            check(ARCHITECTURE.equals(n.get("architecture").asString()));
            check(SHA.matcher(n.get("imageSha256").asString()).matches() && n.get("imageSha256").asString().equals(expectedSha256));
            check(n.get("variants").isArray() && n.get("sources").isArray() && n.get("variants").size() >= 1);
            check("tesseract".equals(n.get("tesseract").get("engine").asString())); // its output stays labelled and separate
            JsonNode p = n.get("payee");
            check(p.isObject() && p.propertyNames().size() == PAYEE.size());
            for (String k : p.propertyNames()) check(PAYEE.contains(k));
            check(DECISIONS.contains(p.get("decision").asString()));
            for (JsonNode r : p.get("reasons")) check(CODE.matcher(r.asString()).matches());
            JsonNode cs = p.get("candidates");
            check(cs.isArray() && cs.size() <= MAX_CANDIDATES);
            int rank = 0;
            for (JsonNode c : cs) {
                check(c.get("rank").asInt() == ++rank && c.get("text").isString() && c.get("text").asString().length() <= MAX_TEXT);
                double s = c.get("rankingScore").asDouble();
                check(s >= 0 && s <= 1);
                check(c.get("supports").isArray() && c.get("supports").size() >= 1);
                for (JsonNode sup : c.get("supports")) check(Set.of("v5", "v6").contains(sup.get("model").asString()) && sup.get("bbox").isArray() && sup.get("bbox").size() == 4);
            }
            if (cs.size() == 0) check(p.get("reasons").size() > 0 && "NEEDS_MANUAL_REVIEW".equals(p.get("decision").asString()));
            return n;
        } catch (OcrClientException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new OcrClientException("AI_RESPONSE_INVALID");
        }
    }

    private static void check(boolean ok) {
        if (!ok) throw new OcrClientException("AI_RESPONSE_INVALID");
    }
}
