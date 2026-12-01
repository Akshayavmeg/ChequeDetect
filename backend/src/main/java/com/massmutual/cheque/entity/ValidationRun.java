package com.massmutual.cheque.entity;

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

/** One validation run (append-only history). Stores codes, booleans and opaque ids only - no OCR or confirmed values. */
@Entity
@Table(name = "validation_runs")
public class ValidationRun {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;

    @Column(name = "cheque_id", nullable = false, updatable = false)
    private UUID chequeId;

    @Column(name = "run_number", nullable = false, updatable = false)
    private int runNumber;

    @Column(nullable = false)
    private String status;

    private String overall;

    @Column(name = "critical_failure", nullable = false)
    private boolean criticalFailure;

    @Column(name = "manual_review_required", nullable = false)
    private boolean manualReviewRequired;

    @Column(name = "banking_source")
    private String bankingSource;

    @Column(name = "rules_version", nullable = false)
    private String rulesVersion;

    @Column(name = "date_policy_id")
    private String datePolicyId;

    @Column(name = "date_policy_status")
    private String datePolicyStatus;

    @Column(name = "ocr_processed_at")
    private OffsetDateTime ocrProcessedAt;

    /** field -> {version, status}; no values. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "inputs_snapshot")
    private String inputsSnapshot;

    @Column(name = "resolved_account_ref")
    private String resolvedAccountRef;

    @Column(name = "resolved_cheque_number")
    private String resolvedChequeNumber;

    // CHAR(4) in PostgreSQL (bpchar): map it as CHAR so schema validation matches (H2 does not distinguish this)
    @JdbcTypeCode(java.sql.Types.CHAR)
    @Column(name = "resolved_bank_code", length = 4)
    private String resolvedBankCode;

    @Column(name = "resolved_cheque_number_reliable", nullable = false)
    private boolean resolvedChequeNumberReliable;

    @Column(name = "requested_by")
    private UUID requestedBy;

    @Column(name = "started_at")
    private OffsetDateTime startedAt;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    protected ValidationRun() {
        // JPA
    }

    public ValidationRun(UUID chequeId, int runNumber, String rulesVersion, UUID requestedBy) {
        this.chequeId = chequeId;
        this.runNumber = runNumber;
        this.rulesVersion = rulesVersion;
        this.requestedBy = requestedBy;
        this.status = "COMPLETED";
        this.startedAt = OffsetDateTime.now();
    }

    public void complete(String overall, boolean critical, boolean review, String bankingSource, String policyId, String policyStatus,
            OffsetDateTime ocrProcessedAt, String inputsSnapshot, String accountRef, String chequeNumber, String bankCode, boolean numberReliable) {
        this.overall = overall;
        this.criticalFailure = critical;
        this.manualReviewRequired = review;
        this.bankingSource = bankingSource;
        this.datePolicyId = policyId;
        this.datePolicyStatus = policyStatus;
        this.ocrProcessedAt = ocrProcessedAt;
        this.inputsSnapshot = inputsSnapshot;
        this.resolvedAccountRef = accountRef;
        this.resolvedChequeNumber = chequeNumber;
        this.resolvedBankCode = bankCode;
        this.resolvedChequeNumberReliable = numberReliable;
        this.completedAt = OffsetDateTime.now();
    }

    public UUID getId() { return id; }
    public UUID getChequeId() { return chequeId; }
    public int getRunNumber() { return runNumber; }
    public String getStatus() { return status; }
    public String getOverall() { return overall; }
    public boolean isCriticalFailure() { return criticalFailure; }
    public boolean isManualReviewRequired() { return manualReviewRequired; }
    public String getBankingSource() { return bankingSource; }
    public String getRulesVersion() { return rulesVersion; }
    public String getDatePolicyId() { return datePolicyId; }
    public String getDatePolicyStatus() { return datePolicyStatus; }
    public OffsetDateTime getOcrProcessedAt() { return ocrProcessedAt; }
    public String getInputsSnapshot() { return inputsSnapshot; }
    public String getResolvedAccountRef() { return resolvedAccountRef; }
    public String getResolvedChequeNumber() { return resolvedChequeNumber; }
    public String getResolvedBankCode() { return resolvedBankCode; }
    public boolean isResolvedChequeNumberReliable() { return resolvedChequeNumberReliable; }
    public OffsetDateTime getCompletedAt() { return completedAt; }
}
