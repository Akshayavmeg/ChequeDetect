package com.massmutual.cheque.review;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One manual review of a cheque (M9). Recording an outcome records the reviewer's assessment only: nothing is approved, rejected or paid. */
@Entity
@Table(name = "manual_review_cases")
public class ManualReviewCase {
    public static final String PENDING = "PENDING", IN_REVIEW = "IN_REVIEW", COMPLETED = "COMPLETED";

    @Id @GeneratedValue(strategy = GenerationType.UUID) @Column(updatable = false, nullable = false) private UUID id;
    @Column(name = "cheque_id", nullable = false, updatable = false) private UUID chequeId;
    @Column(name = "case_number", nullable = false, updatable = false) private int caseNumber;
    @Column(nullable = false) private String status;
    @Column(name = "opened_reason", nullable = false, updatable = false) private String openedReason;
    @Column(name = "opened_by", nullable = false, updatable = false) private UUID openedBy;
    @Column(name = "opened_at", nullable = false, updatable = false) private OffsetDateTime openedAt;
    @Column(name = "assigned_to") private UUID assignedTo;
    @Column(name = "assigned_at") private OffsetDateTime assignedAt;
    @Column(name = "completed_by") private UUID completedBy;
    @Column(name = "completed_at") private OffsetDateTime completedAt;
    private String outcome;
    @Column(name = "outcome_comment") private String outcomeComment;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "evidence_at_completion") private String evidenceAtCompletion;
    @Version private int version;

    protected ManualReviewCase() {}

    public ManualReviewCase(UUID chequeId, int caseNumber, String openedReason, UUID openedBy) {
        this.chequeId = chequeId; this.caseNumber = caseNumber; this.openedReason = openedReason; this.openedBy = openedBy;
        this.openedAt = OffsetDateTime.now(); this.status = PENDING;
    }

    void claim(UUID user) { status = IN_REVIEW; assignedTo = user; assignedAt = OffsetDateTime.now(); }
    void release() { status = PENDING; assignedTo = null; assignedAt = null; }
    void complete(UUID user, String outcome, String comment, String evidenceJson) {
        this.status = COMPLETED; this.outcome = outcome; this.outcomeComment = comment; this.completedBy = user; this.completedAt = OffsetDateTime.now(); this.evidenceAtCompletion = evidenceJson;
    }

    public UUID getId() { return id; }
    public UUID getChequeId() { return chequeId; }
    public int getCaseNumber() { return caseNumber; }
    public String getStatus() { return status; }
    public String getOpenedReason() { return openedReason; }
    public UUID getOpenedBy() { return openedBy; }
    public OffsetDateTime getOpenedAt() { return openedAt; }
    public UUID getAssignedTo() { return assignedTo; }
    public OffsetDateTime getAssignedAt() { return assignedAt; }
    public UUID getCompletedBy() { return completedBy; }
    public OffsetDateTime getCompletedAt() { return completedAt; }
    public String getOutcome() { return outcome; }
    public String getOutcomeComment() { return outcomeComment; }
    public String getEvidenceAtCompletion() { return evidenceAtCompletion; }
    public int getVersion() { return version; }
}
