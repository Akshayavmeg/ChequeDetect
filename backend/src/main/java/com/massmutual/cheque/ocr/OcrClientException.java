package com.massmutual.cheque.ocr;

/** Failure talking to (or validating) the AI service. The code is machine-readable and safe to store and show; no content. */
public class OcrClientException extends RuntimeException {
    private final String code;

    public OcrClientException(String code) {
        super(code);
        this.code = code;
    }

    public String getCode() { return code; }
}
