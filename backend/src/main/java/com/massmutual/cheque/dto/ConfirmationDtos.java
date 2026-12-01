package com.massmutual.cheque.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Confirmation API shapes. They carry personal values (the operator needs to see them): never log them. */
public final class ConfirmationDtos {
    private ConfirmationDtos() {}

    /** action: CONFIRM_AS_READ | CORRECT | MARK_UNREADABLE. value only for CORRECT. expectedVersion = version the client saw (0 if none). */
    public record ConfirmationRequest(String action, String value, Integer expectedVersion) {}

    public record OcrSnapshot(String value, Double confidence, String status, String verification) {}

    public record Current(int version, String status, String value, String confirmedBy, OffsetDateTime confirmedAt) {}

    /** A masked hint (last four digits) for an exact, unique provider match of the OCR account reading. Never used by a rule. */
    public record Suggestion(String maskedAccount) {}

    public record FieldState(String field, OcrSnapshot ocr, Current current, Suggestion suggestion) {}

    public record ConfirmationsResponse(UUID chequeId, List<FieldState> fields) {}

    public record HistoryEntry(int version, boolean current, String status, OcrSnapshot ocr, String confirmedValue, String confirmedBy, OffsetDateTime confirmedAt) {}
}
