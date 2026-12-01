package com.massmutual.cheque.dto;

import java.time.OffsetDateTime;

// Matches docs/api-design.md §1 Error Format exactly.
public record ErrorResponse(
    OffsetDateTime timestamp, int status, String errorCode, String message, String path) {}
