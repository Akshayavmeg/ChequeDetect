package com.massmutual.cheque.exception;

/** Rejected upload (400). errorCode is one of UNSUPPORTED_FILE_TYPE, FILE_TOO_LARGE, INVALID_FILE. */
public class InvalidUploadException extends RuntimeException {

    private final String errorCode;

    public InvalidUploadException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
