package com.massmutual.cheque.review;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** M9 API shapes. They may carry personal values (the reviewer must see them): never log them. There is no payment, approval or rejection field anywhere. */
public final class ReviewDtos {
    private ReviewDtos() {}

    public static final String NOTICE = "Recording an outcome records the reviewer's assessment only. It does not approve, reject or pay anything and triggers no downstream action.";

    public record CaseSummary(UUID caseId, UUID chequeId, String chequeFile, int caseNumber, String status, String openedReason, String openedBy, OffsetDateTime openedAt,
            String assignedTo, OffsetDateTime assignedAt, String outcome, OffsetDateTime completedAt, int version) {}

    public record Event(String type, String actor, OffsetDateTime at, JsonNode detail) {}

    /** What the reviewer must know before recording NO_CONCERN. stale/missing evidence is never presented as fresh. */
    public record Freshness(boolean validationFresh, String validationStatus, Boolean validationCriticalFailure, Boolean decisionFresh, List<String> missingConfirmations,
            List<String> openDisputes, boolean noConcernAllowed, List<String> blockers) {}

    public record CaseDetail(CaseSummary summary, List<Event> events, Freshness freshness, JsonNode cheque, JsonNode ocr, JsonNode dualOcr, JsonNode enhancement, JsonNode fieldDetection,
            JsonNode confirmations, JsonNode validation, JsonNode decision, JsonNode fraud, Map<String, String> sectionErrors, String notice) {}

    public record Suggested(UUID chequeId, String chequeFile, OffsetDateTime uploadedAt, List<String> reasons) {}

    public record OpenRequest(String reason) {}
    public record AssignRequest(String assignee) {}
    public record NoteRequest(String text) {}
    public record DisputeRequest(String field, String reason) {}
    public record ResolveRequest(String field, String resolution) {}
    public record CompleteRequest(String outcome, String comment, Integer expectedVersion) {}
}
