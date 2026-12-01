package com.massmutual.cheque.exception;

import org.springframework.http.HttpStatus;

/** A business-rule failure with its own status and machine-readable code (e.g. 409 OCR_IN_PROGRESS). */
public class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String errorCode;

    public ApiException(HttpStatus status, String errorCode, String message) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
    }

    public HttpStatus getStatus() { return status; }
    public String getErrorCode() { return errorCode; }
}
