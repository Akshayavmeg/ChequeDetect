package com.massmutual.cheque.ocr;

import java.security.MessageDigest;
import java.util.HexFormat;

/** Invented, generic AI-service responses. No real cheque data. */
public final class OcrTestSupport {
    private OcrTestSupport() {}

    static String sha(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String field(String value, Double conf, String status, String verification) {
        return "{\"value\":%s,\"confidence\":%s,\"status\":\"%s\",\"verification\":\"%s\"}"
                .formatted(value == null ? "null" : "\"" + value + "\"", conf == null ? "null" : conf, status, verification);
    }

    /** A complete valid response for the given file hash. */
    public static String valid(String sha, boolean review, String reason) {
        String reasons = reason == null ? "" : "\"" + reason + "\"";
        return """
            {"engineUsed":"paddleocr-ppocrv5-mobile-standard","imageSha256":"%s","pageCount":1,"selectedPage":1,
             "fields":{
               "chequeNumber":%s,"bankName":%s,"ifsc":%s,
               "accountNumber":%s,"payeeName":%s,"amountNumeric":%s,"amountWords":%s,"chequeDate":%s},
             "ocrConfidence":0.95,
             "regions":[{"page":1,"text":"sample","confidence":0.9,"bbox":[1,2,30,40]}],
             "manualReview":{"recommended":%b,"reasons":[%s]},"processingMs":1234}
            """.formatted(
                sha,
                field("123456", 0.97, "DETECTED", "EVALUATED_RULE"),
                field("AXIS BANK", null, "DETECTED", "PROXY_CONSISTENCY"),
                field("UTIB0001234", 0.98, "DETECTED", "EVALUATED_RULE"),
                field(null, null, "NOT_FOUND", "UNVERIFIED_HEURISTIC"),
                field(null, null, "NOT_FOUND", "UNVERIFIED_HEURISTIC"),
                field(null, null, "NOT_FOUND", "UNVERIFIED_HEURISTIC"),
                field(null, null, "NOT_FOUND", "UNVERIFIED_HEURISTIC"),
                field(null, null, "NOT_FOUND", "UNVERIFIED_HEURISTIC"),
                review, reasons);
    }
}
