package com.massmutual.cheque.dualocr;

import com.massmutual.cheque.ocr.OcrClientException;
import com.massmutual.cheque.ocr.OcrResponseValidator;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Strict validation of the experimental service response before anything is stored or shown. Each side must pass the SAME allow-list validation as the production
 * OCR response (so neither can carry a decision or an unknown key), both must belong to the stored file, and both must come from the same detections.
 */
@Component
class DualOcrResponseValidator {
    static final String ARCHITECTURE = "SHARED_V5_DETECTION";
    private static final Set<String> TOP = Set.of("architecture", "baseline", "candidate", "sharedDetection", "models", "processingMs");
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");

    private final OcrResponseValidator single;
    private final ObjectMapper mapper;

    DualOcrResponseValidator(OcrResponseValidator single, ObjectMapper mapper) { this.single = single; this.mapper = mapper; }

    /** @return the parsed response @throws OcrClientException(AI_RESPONSE_INVALID) when anything is off */
    JsonNode validate(String json, String expectedSha256) {
        try {
            JsonNode n = mapper.readTree(json);
            check(n.isObject() && n.propertyNames().size() == TOP.size());
            for (String k : n.propertyNames()) check(TOP.contains(k));
            check(ARCHITECTURE.equals(n.get("architecture").asString()));
            JsonNode b = single.validate(n.get("baseline").toString(), expectedSha256), c = single.validate(n.get("candidate").toString(), expectedSha256);
            // the same detections: region i is the same place in both, so the two readings can be compared side by side
            check(b.get("regions").size() == c.get("regions").size());
            for (int i = 0; i < b.get("regions").size(); i++) check(b.get("regions").get(i).get("bbox").equals(c.get("regions").get(i).get("bbox")));
            JsonNode sd = n.get("sharedDetection");
            check(sd.isObject() && sd.get("pages").isArray() && sd.get("detector").isString());
            JsonNode models = n.get("models");
            check(models.isObject() && models.propertyNames().size() == 2);
            for (String role : new String[] {"baseline", "candidate"}) {
                JsonNode m = models.get(role);
                check(m.isObject() && !m.get("recogniser").asString().isBlank() && !m.get("detector").asString().isBlank() && !m.get("paddleocrVersion").asString().isBlank());
                check(SHA.matcher(m.get("recogniserSha256").asString()).matches() && SHA.matcher(m.get("detectorSha256").asString()).matches());
            }
            check(!models.get("baseline").get("recogniser").asString().equals(models.get("candidate").get("recogniser").asString()));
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
