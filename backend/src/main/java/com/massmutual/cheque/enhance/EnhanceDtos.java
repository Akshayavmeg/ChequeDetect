package com.massmutual.cheque.enhance;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Experimental enhancement API shapes. They carry personal values (the operator must see them): never log them. There is deliberately no chosen value, merged result or approval. */
public final class EnhanceDtos {
    private EnhanceDtos() {}

    public record Status(boolean enabled, boolean preprocessingEnabled, boolean tesseractEnabled, List<String> variants) {}

    /** status: DISABLED | NOT_RUN | RUNNING | COMPLETED | FAILED. result = the validated service response, stored unmodified. */
    public record RunView(UUID chequeId, String status, UUID runId, OffsetDateTime completedAt, String errorCode, JsonNode result, String notice) {}

    /** The operator picks the candidate with this rank from the stored run (the server copies its text; the client never supplies it). expectedVersion = the PAYEE_NAME confirmation version the client saw (0 if none). */
    public record SelectPayee(UUID runId, Integer rank, Integer expectedVersion) {}
}
