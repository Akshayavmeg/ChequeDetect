package com.massmutual.cheque.fraud;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "fraud_module_results")
public class FraudModuleResultRow {
    @Id @GeneratedValue(strategy = GenerationType.UUID) @Column(updatable = false, nullable = false) private UUID id;
    @Column(name = "run_id", nullable = false, updatable = false) private UUID runId;
    @Column(nullable = false, updatable = false) private String module;
    @Column(nullable = false, updatable = false) private String status;
    @Column(name = "reason_code", updatable = false) private String reasonCode;
    @Column(name = "duration_ms", updatable = false) private Integer durationMs;
    @Column(name = "module_version", updatable = false) private String moduleVersion;
    @JdbcTypeCode(SqlTypes.JSON) @Column(updatable = false) private String limitations;
    @JdbcTypeCode(SqlTypes.JSON) @Column(updatable = false) private String measurements;

    protected FraudModuleResultRow() {}

    public FraudModuleResultRow(UUID runId, String module, String status, String reasonCode, Integer durationMs, String moduleVersion, String limitations, String measurements) {
        this.runId = runId;
        this.module = module;
        this.status = status;
        this.reasonCode = reasonCode;
        this.durationMs = durationMs;
        this.moduleVersion = moduleVersion;
        this.limitations = limitations;
        this.measurements = measurements;
    }

    public UUID getRunId() { return runId; }
    public String getModule() { return module; }
    public String getStatus() { return status; }
    public String getReasonCode() { return reasonCode; }
    public Integer getDurationMs() { return durationMs; }
    public String getModuleVersion() { return moduleVersion; }
    public String getLimitations() { return limitations; }
    public String getMeasurements() { return measurements; }
}
