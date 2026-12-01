package com.massmutual.cheque.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One rule's result within a run, exactly as the rule (and its guard) produced it. JSON columns hold codes/evidence/detail only. */
@Entity
@Table(name = "validation_results")
public class ValidationResultRow {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;

    @Column(name = "run_id", nullable = false, updatable = false)
    private UUID runId;

    @Column(nullable = false, updatable = false)
    private String rule;

    @Column(nullable = false, updatable = false)
    private String outcome;

    @Column(nullable = false, updatable = false)
    private String severity;

    @Column(name = "manual_review", nullable = false, updatable = false)
    private boolean manualReview;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false)
    private String codes;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false)
    private String evidence;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(updatable = false)
    private String policy;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "refs", updatable = false)
    private String refs;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(updatable = false)
    private String detail;

    protected ValidationResultRow() {
        // JPA
    }

    public ValidationResultRow(UUID runId, String rule, String outcome, String severity, boolean manualReview, String codes, String evidence,
            String policy, String refs, String detail) {
        this.runId = runId;
        this.rule = rule;
        this.outcome = outcome;
        this.severity = severity;
        this.manualReview = manualReview;
        this.codes = codes;
        this.evidence = evidence;
        this.policy = policy;
        this.refs = refs;
        this.detail = detail;
    }

    public UUID getRunId() { return runId; }
    public String getRule() { return rule; }
    public String getOutcome() { return outcome; }
    public String getSeverity() { return severity; }
    public boolean isManualReview() { return manualReview; }
    public String getCodes() { return codes; }
    public String getEvidence() { return evidence; }
    public String getPolicy() { return policy; }
    public String getRefs() { return refs; }
    public String getDetail() { return detail; }
}
