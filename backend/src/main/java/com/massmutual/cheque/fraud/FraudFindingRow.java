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

/** One finding as the module (and its guard) produced it. JSON columns hold basis names, boxes, record ids and small numbers only. */
@Entity
@Table(name = "fraud_findings")
public class FraudFindingRow {
    @Id @GeneratedValue(strategy = GenerationType.UUID) @Column(updatable = false, nullable = false) private UUID id;
    @Column(name = "run_id", nullable = false, updatable = false) private UUID runId;
    @Column(nullable = false, updatable = false) private String module;
    @Column(nullable = false, updatable = false) private String tier;
    @Column(nullable = false, updatable = false) private String code;
    @Column(updatable = false) private String strength;
    @JdbcTypeCode(SqlTypes.JSON) @Column(nullable = false, updatable = false) private String evidence;
    @JdbcTypeCode(SqlTypes.JSON) @Column(updatable = false) private String regions;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "refs", updatable = false) private String refs;
    @JdbcTypeCode(SqlTypes.JSON) @Column(updatable = false) private String detail;

    protected FraudFindingRow() {}

    public FraudFindingRow(UUID runId, String module, String tier, String code, String strength, String evidence, String regions, String refs, String detail) {
        this.runId = runId;
        this.module = module;
        this.tier = tier;
        this.code = code;
        this.strength = strength;
        this.evidence = evidence;
        this.regions = regions;
        this.refs = refs;
        this.detail = detail;
    }

    public UUID getRunId() { return runId; }
    public String getModule() { return module; }
    public String getTier() { return tier; }
    public String getCode() { return code; }
    public String getStrength() { return strength; }
    public String getEvidence() { return evidence; }
    public String getRegions() { return regions; }
    public String getRefs() { return refs; }
    public String getDetail() { return detail; }
}
