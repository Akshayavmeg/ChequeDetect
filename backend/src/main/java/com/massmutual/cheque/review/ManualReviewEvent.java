package com.massmutual.cheque.review;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Append-only review history (written once, never updated). */
@Entity
@Table(name = "manual_review_events")
public class ManualReviewEvent {
    @Id @GeneratedValue(strategy = GenerationType.UUID) @Column(updatable = false, nullable = false) private UUID id;
    @Column(name = "case_id", nullable = false, updatable = false) private UUID caseId;
    @Column(name = "cheque_id", nullable = false, updatable = false) private UUID chequeId;
    @Column(name = "event_type", nullable = false, updatable = false) private String eventType;
    @Column(name = "actor_id", nullable = false, updatable = false) private UUID actorId;
    @Column(name = "created_at", nullable = false, updatable = false) private OffsetDateTime createdAt;
    @JdbcTypeCode(SqlTypes.JSON) @Column(updatable = false) private String detail;

    protected ManualReviewEvent() {}

    public ManualReviewEvent(UUID caseId, UUID chequeId, String eventType, UUID actorId, String detail) {
        this.caseId = caseId; this.chequeId = chequeId; this.eventType = eventType; this.actorId = actorId; this.detail = detail; this.createdAt = OffsetDateTime.now();
    }

    public UUID getCaseId() { return caseId; }
    public UUID getChequeId() { return chequeId; }
    public String getEventType() { return eventType; }
    public UUID getActorId() { return actorId; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public String getDetail() { return detail; }
}
