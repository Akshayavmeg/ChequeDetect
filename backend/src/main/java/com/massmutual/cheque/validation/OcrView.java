package com.massmutual.cheque.validation;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Typed read-only view of the stored (already validated) OCR payload. Rules never see regions or full text. */
public record OcrView(Map<String, Field> fields, Set<String> reviewReasons, OffsetDateTime processedAt) {

    public record Field(String value, Double confidence, String status, String verification) {
        public boolean detected() { return "DETECTED".equals(status) && value != null; }
    }

    public static final Field MISSING = new Field(null, null, "NOT_FOUND", null);

    public Field field(String key) { return fields.getOrDefault(key, MISSING); }

    public static OcrView of(Map<String, Field> fields, Set<String> reasons, OffsetDateTime processedAt) {
        return new OcrView(Map.copyOf(fields), Set.copyOf(reasons), processedAt);
    }

    public static OcrView parse(String payloadJson, OffsetDateTime processedAt, ObjectMapper mapper) {
        JsonNode n = mapper.readTree(payloadJson);
        Map<String, Field> f = new HashMap<>();
        for (String key : n.get("fields").propertyNames()) {
            JsonNode v = n.get("fields").get(key);
            f.put(key, new Field(
                    v.get("value").isNull() ? null : v.get("value").asString(),
                    v.get("confidence").isNull() ? null : v.get("confidence").asDouble(),
                    v.get("status").asString(),
                    v.get("verification").asString()));
        }
        Set<String> reasons = new HashSet<>();
        n.get("manualReview").get("reasons").forEach(r -> reasons.add(r.asString()));
        return of(f, reasons, processedAt);
    }

    /** Reliability flag (design 3.2): low confidence, Canara layout (measured 4/10), or taken from a longer digit run. */
    public boolean chequeNumberFlagged(double minConfidence) {
        Field n = field("chequeNumber");
        return n.confidence() == null
                || n.confidence() < minConfidence
                || "CANARA BANK".equals(field("bankName").value())
                || reviewReasons.contains("CHEQUE_NUMBER_FROM_LONGER_DIGIT_RUN");
    }

    public boolean ifscFlagged(double minConfidence) {
        Field i = field("ifsc");
        return i.confidence() == null || i.confidence() < minConfidence;
    }
}
