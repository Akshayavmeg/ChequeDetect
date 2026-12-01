package com.massmutual.cheque.ocr;

import java.util.Iterator;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Strict allow-list validation of the AI service response before anything is stored or shown.
 * The AI service only extracts: any decision-like or unknown key is rejected, so it cannot approve or reject a cheque.
 */
@Component
public class OcrResponseValidator {

    static final Set<String> TOP = Set.of("engineUsed", "imageSha256", "pageCount", "selectedPage", "fields", "ocrConfidence", "regions", "manualReview", "processingMs");
    static final Set<String> FIELDS = Set.of("chequeNumber", "bankName", "ifsc", "accountNumber", "payeeName", "amountNumeric", "amountWords", "chequeDate");
    static final Set<String> STATUS = Set.of("DETECTED", "NOT_FOUND", "UNSUPPORTED");
    static final Set<String> VERIFICATION = Set.of("EVALUATED_RULE", "PROXY_CONSISTENCY", "UNVERIFIED_HEURISTIC");
    static final Set<String> BANKS = Set.of("AXIS BANK", "CANARA BANK", "ICICI BANK", "SYNDICATE BANK");
    static final Pattern CHEQUE_NO = Pattern.compile("\\d{6}");
    static final Pattern IFSC = Pattern.compile("[A-Z]{4}0[A-Z0-9]{6}");
    static final Pattern CODE = Pattern.compile("[A-Z_]{1,60}");
    static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    static final int MAX_REGIONS = 2000, MAX_TEXT = 1000, MAX_REASONS = 30;

    private final ObjectMapper mapper;

    public OcrResponseValidator(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** @return the parsed response @throws OcrClientException(AI_RESPONSE_INVALID) when anything is off */
    public JsonNode validate(String json, String expectedSha256) {
        try {
            JsonNode n = mapper.readTree(json);
            check(n.isObject());
            for (Iterator<String> it = n.propertyNames().iterator(); it.hasNext(); ) check(TOP.contains(it.next()));
            check(n.propertyNames().size() == TOP.size());
            check(n.get("engineUsed").isString() && !n.get("engineUsed").asString().isBlank() && n.get("engineUsed").asString().length() <= 60);
            String sha = n.get("imageSha256").asString();
            check(SHA256.matcher(sha).matches() && sha.equals(expectedSha256)); // the result must belong to the file we stored
            int pages = intIn(n.get("pageCount"), 1, 100), sel = intIn(n.get("selectedPage"), 1, 100);
            check(sel <= pages);
            intIn(n.get("processingMs"), 0, Integer.MAX_VALUE);
            JsonNode oc = n.get("ocrConfidence");
            check(oc.isNull() || unit(oc));

            JsonNode f = n.get("fields");
            check(f.isObject() && f.propertyNames().size() == FIELDS.size());
            for (String name : FIELDS) field(name, f.get(name));

            JsonNode regions = n.get("regions");
            check(regions.isArray() && regions.size() <= MAX_REGIONS);
            for (JsonNode r : regions) {
                check(r.isObject() && r.get("text").isString() && r.get("text").asString().length() <= MAX_TEXT && unit(r.get("confidence")));
                intIn(r.get("page"), 1, 100);
                JsonNode b = r.get("bbox");
                check(b.isArray() && b.size() == 4);
                for (JsonNode c : b) intIn(c, -1, 1_000_000);
            }
            JsonNode m = n.get("manualReview");
            check(m.isObject() && m.get("recommended").isBoolean() && m.get("reasons").isArray() && m.get("reasons").size() <= MAX_REASONS);
            for (JsonNode r : m.get("reasons")) check(r.isString() && CODE.matcher(r.asString()).matches());
            check(m.get("recommended").asBoolean() == (m.get("reasons").size() > 0));
            return n;
        } catch (OcrClientException e) {
            throw e;
        } catch (RuntimeException e) { // malformed JSON, missing key (NPE), wrong node type
            throw invalid();
        }
    }

    private void field(String name, JsonNode f) {
        check(f.isObject() && f.propertyNames().size() == 4);
        String status = f.get("status").asString();
        check(STATUS.contains(status) && VERIFICATION.contains(f.get("verification").asString()));
        JsonNode v = f.get("value"), c = f.get("confidence");
        if (!status.equals("DETECTED")) { // values are never invented: no value without DETECTED
            check(v.isNull() && c.isNull());
            return;
        }
        check(v.isString() && v.asString().length() <= MAX_TEXT && (c.isNull() || unit(c)));
        String s = v.asString();
        switch (name) {
            case "chequeNumber" -> check(CHEQUE_NO.matcher(s).matches() && !c.isNull());
            case "ifsc" -> check(IFSC.matcher(s).matches() && !c.isNull());
            case "bankName" -> check(BANKS.contains(s));
            default -> { }
        }
    }

    private static boolean unit(JsonNode n) {
        return n.isNumber() && n.asDouble() >= 0 && n.asDouble() <= 1;
    }

    private static int intIn(JsonNode n, int lo, int hi) {
        check(n.isIntegralNumber() && n.asInt() >= lo && n.asInt() <= hi);
        return n.asInt();
    }

    private static void check(boolean ok) {
        if (!ok) throw invalid();
    }

    private static OcrClientException invalid() {
        return new OcrClientException("AI_RESPONSE_INVALID");
    }
}
