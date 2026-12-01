package com.massmutual.cheque.ocr;

/** Port to the AI service so the processing flow can be tested without a network. */
public interface OcrClient {
    /** @return the AI service's JSON response body @throws OcrClientException with a stable error code */
    String extract(byte[] file);
}
