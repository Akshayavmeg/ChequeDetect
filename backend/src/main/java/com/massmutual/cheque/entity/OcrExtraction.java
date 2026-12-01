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

/** One row per cheque (cheque_id is UNIQUE). Holds the validated AI response, or the error code of the last failure. */
@Entity
@Table(name = "ocr_extractions")
public class OcrExtraction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;

    @Column(name = "cheque_id", nullable = false, updatable = false, unique = true)
    private UUID chequeId;

    @Column(name = "engine_used")
    private String engineUsed;

    /** Validated AI response JSON (fields, regions, review recommendation). Private data: never logged. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_ocr_payload")
    private String payload;

    @Column(name = "error_code")
    private String errorCode;

    @Column(name = "manual_review_recommended")
    private Boolean manualReviewRecommended;

    @Column(name = "processed_at")
    private OffsetDateTime processedAt;

    protected OcrExtraction() {
        // JPA
    }

    public OcrExtraction(UUID chequeId) {
        this.chequeId = chequeId;
    }

    public void succeed(String engine, String json, boolean manualReview) {
        this.engineUsed = engine;
        this.payload = json;
        this.manualReviewRecommended = manualReview;
        this.errorCode = null;
        this.processedAt = OffsetDateTime.now();
    }

    public void fail(String code) {
        this.payload = null;
        this.manualReviewRecommended = null;
        this.errorCode = code;
        this.processedAt = OffsetDateTime.now();
    }

    public UUID getChequeId() { return chequeId; }
    public String getEngineUsed() { return engineUsed; }
    public String getPayload() { return payload; }
    public String getErrorCode() { return errorCode; }
    public Boolean getManualReviewRecommended() { return manualReviewRecommended; }
    public OffsetDateTime getProcessedAt() { return processedAt; }
}
