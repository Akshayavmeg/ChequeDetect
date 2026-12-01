package com.massmutual.cheque.decision;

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

/**
 * One M8 decision computation. APPEND-ONLY: a row is written once, complete, and never updated or deleted by application code (every column is updatable=false
 * and there are no setters). Holds ids, codes and versions only; never cheque values, OCR text, account numbers or payee names.
 */
@Entity
@Table(name = "decision_runs")
public class DecisionRun {
    @Id @GeneratedValue(strategy = GenerationType.UUID) @Column(updatable = false, nullable = false) private UUID id;
    @Column(name = "cheque_id", nullable = false, updatable = false) private UUID chequeId;
    @Column(name = "run_number", nullable = false, updatable = false) private int runNumber;
    @Column(nullable = false, updatable = false) private String status;
    @Column(updatable = false) private String recommendation;
    @Column(name = "risk_category", updatable = false) private String riskCategory;
    @Column(name = "deciding_gate", updatable = false) private String decidingGate;
    @Column(name = "decision_mode", nullable = false, updatable = false) private String decisionMode;
    @Column(name = "policy_version", nullable = false, updatable = false) private String policyVersion;
    @Column(name = "policy_config_hash", nullable = false, updatable = false) private String policyConfigHash;
    @Column(name = "engine_version", nullable = false, updatable = false) private String engineVersion;
    @Column(name = "m5_run_id", updatable = false) private UUID m5RunId;
    @Column(name = "fraud_run_id", updatable = false) private UUID fraudRunId;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "inputs_snapshot", updatable = false) private String inputsSnapshot;
    @JdbcTypeCode(SqlTypes.JSON) @Column(updatable = false) private String reasons;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "evidence_status", updatable = false) private String evidenceStatus;
    @JdbcTypeCode(SqlTypes.JSON) @Column(updatable = false) private String limitations;
    @Column(name = "requested_by", updatable = false) private UUID requestedBy;
    @Column(name = "started_at", nullable = false, updatable = false) private OffsetDateTime startedAt;
    @Column(name = "completed_at", updatable = false) private OffsetDateTime completedAt;
    @Column(name = "error_code", updatable = false) private String errorCode;

    protected DecisionRun() {}

    public static DecisionRun completed(UUID chequeId, int runNumber, UUID requestedBy, String recommendation, String riskCategory, String gate, String policyVersion, String configHash,
            UUID m5RunId, UUID fraudRunId, String snapshot, String reasons, String evidence, String limitations, OffsetDateTime startedAt) {
        DecisionRun r = new DecisionRun(chequeId, runNumber, requestedBy, "COMPLETED", policyVersion, configHash, startedAt);
        r.recommendation = recommendation; r.riskCategory = riskCategory; r.decidingGate = gate; r.m5RunId = m5RunId; r.fraudRunId = fraudRunId;
        r.inputsSnapshot = snapshot; r.reasons = reasons; r.evidenceStatus = evidence; r.limitations = limitations; r.completedAt = OffsetDateTime.now();
        return r;
    }

    public static DecisionRun failed(UUID chequeId, int runNumber, UUID requestedBy, String policyVersion, String configHash, String errorCode, OffsetDateTime startedAt) {
        DecisionRun r = new DecisionRun(chequeId, runNumber, requestedBy, "FAILED", policyVersion, configHash, startedAt);
        r.errorCode = errorCode; r.completedAt = OffsetDateTime.now();
        return r;
    }

    private DecisionRun(UUID chequeId, int runNumber, UUID requestedBy, String status, String policyVersion, String configHash, OffsetDateTime startedAt) {
        this.chequeId = chequeId; this.runNumber = runNumber; this.requestedBy = requestedBy; this.status = status; this.decisionMode = "RECOMMENDATION_ONLY";
        this.policyVersion = policyVersion; this.policyConfigHash = configHash; this.engineVersion = DecisionEngine.ENGINE_VERSION; this.startedAt = startedAt;
    }

    public UUID getId() { return id; }
    public UUID getChequeId() { return chequeId; }
    public int getRunNumber() { return runNumber; }
    public String getStatus() { return status; }
    public String getRecommendation() { return recommendation; }
    public String getRiskCategory() { return riskCategory; }
    public String getDecidingGate() { return decidingGate; }
    public String getDecisionMode() { return decisionMode; }
    public String getPolicyVersion() { return policyVersion; }
    public String getPolicyConfigHash() { return policyConfigHash; }
    public String getEngineVersion() { return engineVersion; }
    public UUID getM5RunId() { return m5RunId; }
    public UUID getFraudRunId() { return fraudRunId; }
    public String getInputsSnapshot() { return inputsSnapshot; }
    public String getReasons() { return reasons; }
    public String getEvidenceStatus() { return evidenceStatus; }
    public String getLimitations() { return limitations; }
    public OffsetDateTime getStartedAt() { return startedAt; }
    public OffsetDateTime getCompletedAt() { return completedAt; }
    public String getErrorCode() { return errorCode; }
}
