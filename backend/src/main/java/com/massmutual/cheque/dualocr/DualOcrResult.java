package com.massmutual.cheque.dualocr;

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

/** One model's complete output for a run (role BASELINE or CANDIDATE), with the identity of the model that produced it. Append-only. Private data: never logged. */
@Entity
@Table(name = "dual_ocr_results")
public class DualOcrResult {
    @Id @GeneratedValue(strategy = GenerationType.UUID) @Column(updatable = false, nullable = false) private UUID id;
    @Column(name = "run_id", nullable = false, updatable = false) private UUID runId;
    @Column(nullable = false, updatable = false) private String role;
    @Column(name = "model_name", nullable = false, updatable = false) private String modelName;
    @Column(name = "model_version", nullable = false, updatable = false) private String modelVersion;
    @Column(name = "model_hash", nullable = false, updatable = false) private String modelHash;
    @Column(name = "detector_name", nullable = false, updatable = false) private String detectorName;
    @Column(name = "detector_hash", nullable = false, updatable = false) private String detectorHash;
    @Column(name = "engine_used", nullable = false, updatable = false) private String engineUsed;
    /** The validated extraction exactly as returned: fields (value, confidence, status), regions (text, confidence, bbox), review reasons. */
    @JdbcTypeCode(SqlTypes.JSON) @Column(nullable = false, updatable = false) private String payload;
    @Column(name = "manual_review_recommended", nullable = false, updatable = false) private boolean manualReviewRecommended;
    @Column(name = "processed_at", nullable = false, updatable = false) private OffsetDateTime processedAt;

    protected DualOcrResult() {}

    public DualOcrResult(UUID runId, String role, String modelName, String modelVersion, String modelHash, String detectorName, String detectorHash, String engineUsed,
            String payload, boolean manualReview) {
        this.runId = runId; this.role = role; this.modelName = modelName; this.modelVersion = modelVersion; this.modelHash = modelHash;
        this.detectorName = detectorName; this.detectorHash = detectorHash; this.engineUsed = engineUsed; this.payload = payload;
        this.manualReviewRecommended = manualReview; this.processedAt = OffsetDateTime.now();
    }

    public UUID getRunId() { return runId; }
    public String getRole() { return role; }
    public String getModelName() { return modelName; }
    public String getModelVersion() { return modelVersion; }
    public String getModelHash() { return modelHash; }
    public String getDetectorName() { return detectorName; }
    public String getDetectorHash() { return detectorHash; }
    public String getEngineUsed() { return engineUsed; }
    public String getPayload() { return payload; }
    public boolean isManualReviewRecommended() { return manualReviewRecommended; }
    public OffsetDateTime getProcessedAt() { return processedAt; }
}
