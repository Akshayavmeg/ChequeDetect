package com.massmutual.cheque.signature;

/** Port to the AI service's signature analysis (extraction + reference retrieval + Siamese comparison). Returns the AI service's JSON. */
public interface SignatureClient {
    String analyze(byte[] image, String chequeNumber, String accountNumber);
}
