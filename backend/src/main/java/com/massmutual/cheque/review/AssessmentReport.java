package com.massmutual.cheque.review;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

/** One immutable Operator submission of the complete cheque assessment. It is never updated: a new submission is a new version. */
@Entity
@Table(name = "assessment_reports")
public class AssessmentReport {
    @Id @GeneratedValue(strategy = GenerationType.UUID) @Column(updatable = false, nullable = false) private UUID id;
    @Column(name = "cheque_id", nullable = false, updatable = false) private UUID chequeId;
    @Column(name = "case_id", updatable = false) private UUID caseId;
    @Column(nullable = false, updatable = false) private int version;
    @Column(name = "submitted_by", nullable = false, updatable = false) private UUID submittedBy;
    @Column(name = "submitted_at", nullable = false, updatable = false) private OffsetDateTime submittedAt = OffsetDateTime.now();
    @Column(name = "operator_comment", updatable = false, length = 2000) private String operatorComment;
    @Column(nullable = false, updatable = false, columnDefinition = "TEXT") private String snapshot;

    protected AssessmentReport() {}

    public AssessmentReport(UUID chequeId, UUID caseId, int version, UUID submittedBy, String operatorComment, String snapshot) {
        this.chequeId = chequeId;
        this.caseId = caseId;
        this.version = version;
        this.submittedBy = submittedBy;
        this.operatorComment = operatorComment;
        this.snapshot = snapshot;
    }

    public UUID getId() { return id; }
    public UUID getChequeId() { return chequeId; }
    public UUID getCaseId() { return caseId; }
    public int getVersion() { return version; }
    public UUID getSubmittedBy() { return submittedBy; }
    public OffsetDateTime getSubmittedAt() { return submittedAt; }
    public String getOperatorComment() { return operatorComment; }
    public String getSnapshot() { return snapshot; }
}
