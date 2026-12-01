package com.massmutual.cheque.fielddetect;

import com.massmutual.cheque.ocr.OcrClientException;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Strict allow-list validation of the detector response. A detection is ONLY a class, a score and a box in the original image's pixels: no text, no decision, no "absent" claim. */
@Component
class FieldDetectValidator {
    static final List<String> CLASSES = List.of("bank_name", "cheque_number", "date", "payee", "amount_figures", "amount_words", "ifsc", "account_number");
    private static final Set<String> TOP = Set.of("schema", "imageSha256", "imageSize", "model", "detections", "processingMs", "note");
    private static final Set<String> DET = Set.of("class", "score", "bbox", "source");
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");
    private final ObjectMapper mapper;

    FieldDetectValidator(ObjectMapper mapper) { this.mapper = mapper; }

    JsonNode validate(String json, String expectedSha) {
        try {
            JsonNode n = mapper.readTree(json);
            check(n.isObject() && n.propertyNames().size() == TOP.size());
            for (String k : n.propertyNames()) check(TOP.contains(k));
            check("FIELD_DETECT_V1".equals(n.get("schema").asString()) && SHA.matcher(n.get("imageSha256").asString()).matches() && n.get("imageSha256").asString().equals(expectedSha));
            int w = n.get("imageSize").get("width").asInt(), h = n.get("imageSize").get("height").asInt();
            check(w > 0 && h > 0);
            check(n.get("model").isObject() && n.get("model").hasNonNull("name") && n.get("model").hasNonNull("sha256"));
            JsonNode ds = n.get("detections");
            check(ds.isArray() && ds.size() <= 100);
            for (JsonNode d : ds) {
                check(d.isObject() && d.propertyNames().size() == DET.size());
                for (String k : d.propertyNames()) check(DET.contains(k));
                check(CLASSES.contains(d.get("class").asString()));
                double s = d.get("score").asDouble();
                check(s >= 0 && s <= 1);
                JsonNode b = d.get("bbox");
                check(b.isArray() && b.size() == 4);
                double x0 = b.get(0).asDouble(), y0 = b.get(1).asDouble(), x1 = b.get(2).asDouble(), y1 = b.get(3).asDouble();
                check(x0 >= 0 && y0 >= 0 && x1 > x0 && y1 > y0 && x1 <= w + 1 && y1 <= h + 1);
            }
            return n;
        } catch (OcrClientException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new OcrClientException("AI_RESPONSE_INVALID");
        }
    }

    private static void check(boolean ok) { if (!ok) throw new OcrClientException("AI_RESPONSE_INVALID"); }
}
