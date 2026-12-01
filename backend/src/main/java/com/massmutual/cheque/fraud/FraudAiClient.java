package com.massmutual.cheque.fraud;

/** Port to the AI service's fraud endpoints (integrity facts + indicators; signature region + quality). Raw JSON in, validated by FraudAiResponseValidator. */
public interface FraudAiClient {
    String integrity(byte[] file);

    /** boxesJson = OCR text-region boxes only (page + bbox); the recognised text is never sent. */
    String signatureAssess(byte[] file, String boxesJson);
}
