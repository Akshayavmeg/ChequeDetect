package com.massmutual.cheque.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

/** One eight-field validation run (append-only). A new run is stored only when the outcome differs from the latest one (idempotent). */
@Entity
@Table(name = "field_validation_runs")
public class FieldValidationRun {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;
    @Column(name = "cheque_id", nullable = false, updatable = false) private UUID chequeId;
    @Column(name = "run_number", nullable = false, updatable = false) private int runNumber;
    @Column(name = "validated_at", nullable = false, updatable = false) private OffsetDateTime validatedAt;
    @Column(name = "requested_by", updatable = false) private UUID requestedBy;
    @Column(name = "banking_source", updatable = false) private String bankingSource;
    @Column(name = "result_hash", nullable = false, updatable = false, length = 64) private String resultHash;

    protected FieldValidationRun() {}

    public FieldValidationRun(UUID chequeId, int runNumber, OffsetDateTime validatedAt, UUID requestedBy, String bankingSource, String resultHash) {
        this.chequeId = chequeId; this.runNumber = runNumber; this.validatedAt = validatedAt; this.requestedBy = requestedBy; this.bankingSource = bankingSource; this.resultHash = resultHash;
    }

    public UUID getId() { return id; }
    public UUID getChequeId() { return chequeId; }
    public int getRunNumber() { return runNumber; }
    public OffsetDateTime getValidatedAt() { return validatedAt; }
    public UUID getRequestedBy() { return requestedBy; }
    public String getBankingSource() { return bankingSource; }
    public String getResultHash() { return resultHash; }
}
