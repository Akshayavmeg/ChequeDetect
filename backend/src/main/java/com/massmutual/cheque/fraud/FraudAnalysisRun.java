package com.massmutual.cheque.fraud;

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

/** One fraud-analysis run (append-only history; only RUNNING -> COMPLETED/FAILED transitions). Stores codes and ids, never cheque values. */
@Entity
@Table(name = "fraud_analysis_runs")
public class FraudAnalysisRun {
    @Id @GeneratedValue(strategy = GenerationType.UUID) @Column(updatable = false, nullable = false) private UUID id;
    @Column(name = "cheque_id", nullable = false, updatable = false) private UUID chequeId;
    @Column(name = "run_number", nullable = false, updatable = false) private int runNumber;
    @Column(nullable = false) private String status;
    @Column(name = "requested_by", updatable = false) private UUID requestedBy;
    @Column(name = "started_at", nullable = false, updatable = false) private OffsetDateTime startedAt;
    @Column(name = "completed_at") private OffsetDateTime completedAt;
    @Column(name = "rules_version", nullable = false, updatable = false) private String rulesVersion;
    @Column(name = "config_hash", updatable = false) private String configHash;
    @Column(name = "ocr_processed_at") private OffsetDateTime ocrProcessedAt;
    @Column(name = "m5_run_id") private UUID m5RunId;
    @Column(name = "review_priority") private String reviewPriority;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "priority_contributions") private String priorityContributions;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "modules_not_assessed") private String modulesNotAssessed;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "context") private String context;
    @Column(name = "error_code") private String errorCode;

    protected FraudAnalysisRun() {}

    public FraudAnalysisRun(UUID chequeId, int runNumber, UUID requestedBy, String rulesVersion, String configHash) {
        this.chequeId = chequeId;
        this.runNumber = runNumber;
        this.requestedBy = requestedBy;
        this.rulesVersion = rulesVersion;
        this.configHash = configHash;
        this.status = "RUNNING";
        this.startedAt = OffsetDateTime.now();
    }

    public void complete(String priority, String contributions, String notAssessed, String context, OffsetDateTime ocrProcessedAt, UUID m5RunId) {
        this.status = "COMPLETED";
        this.reviewPriority = priority;
        this.priorityContributions = contributions;
        this.modulesNotAssessed = notAssessed;
        this.context = context;
        this.ocrProcessedAt = ocrProcessedAt;
        this.m5RunId = m5RunId;
        this.completedAt = OffsetDateTime.now();
    }

    public void fail(String code) {
        this.status = "FAILED";
        this.errorCode = code;
        this.completedAt = OffsetDateTime.now();
    }

    public UUID getId() { return id; }
    public UUID getChequeId() { return chequeId; }
    public int getRunNumber() { return runNumber; }
    public String getStatus() { return status; }
    public OffsetDateTime getStartedAt() { return startedAt; }
    public OffsetDateTime getCompletedAt() { return completedAt; }
    public String getRulesVersion() { return rulesVersion; }
    public OffsetDateTime getOcrProcessedAt() { return ocrProcessedAt; }
    public UUID getM5RunId() { return m5RunId; }
    public String getReviewPriority() { return reviewPriority; }
    public String getPriorityContributions() { return priorityContributions; }
    public String getModulesNotAssessed() { return modulesNotAssessed; }
    public String getContext() { return context; }
    public String getErrorCode() { return errorCode; }
}
