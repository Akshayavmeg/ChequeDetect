package com.massmutual.cheque.fraud;

/** The AI service failed or answered something unacceptable. Code only, never content. */
public class FraudAiException extends RuntimeException {
    private final String code;

    public FraudAiException(String code) {
        super(code);
        this.code = code;
    }

    public String getCode() { return code; }
}
