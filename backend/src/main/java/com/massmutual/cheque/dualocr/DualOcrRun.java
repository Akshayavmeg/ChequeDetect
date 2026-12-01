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

/** One experimental comparison of a cheque. APPEND-ONLY: written once, complete (no setters, every column updatable=false). */
@Entity
@Table(name = "dual_ocr_runs")
public class DualOcrRun {
    @Id @GeneratedValue(strategy = GenerationType.UUID) @Column(updatable = false, nullable = false) private UUID id;
    @Column(name = "cheque_id", nullable = false, updatable = false) private UUID chequeId;
    @Column(name = "run_number", nullable = false, updatable = false) private int runNumber;
    @Column(nullable = false, updatable = false) private String status;
    @Column(nullable = false, updatable = false) private String architecture;
    @Column(name = "image_sha256", updatable = false) private String imageSha256;
    /** Detector polygons shared by both recognisers (image pixel coordinates). */
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "shared_detection", updatable = false) private String sharedDetection;
    @Column(name = "processing_ms", updatable = false) private Integer processingMs;
    @Column(name = "requested_by", updatable = false) private UUID requestedBy;
    @Column(name = "started_at", nullable = false, updatable = false) private OffsetDateTime startedAt;
    @Column(name = "completed_at", updatable = false) private OffsetDateTime completedAt;
    @Column(name = "error_code", updatable = false) private String errorCode;

    protected DualOcrRun() {}

    public static DualOcrRun completed(UUID chequeId, int runNumber, UUID by, String architecture, String sha, String sharedDetection, int ms, OffsetDateTime startedAt) {
        DualOcrRun r = new DualOcrRun(chequeId, runNumber, by, "COMPLETED", architecture, startedAt);
        r.imageSha256 = sha; r.sharedDetection = sharedDetection; r.processingMs = ms;
        return r;
    }

    public static DualOcrRun failed(UUID chequeId, int runNumber, UUID by, String architecture, String errorCode, OffsetDateTime startedAt) {
        DualOcrRun r = new DualOcrRun(chequeId, runNumber, by, "FAILED", architecture, startedAt);
        r.errorCode = errorCode;
        return r;
    }

    private DualOcrRun(UUID chequeId, int runNumber, UUID by, String status, String architecture, OffsetDateTime startedAt) {
        this.chequeId = chequeId; this.runNumber = runNumber; this.requestedBy = by; this.status = status; this.architecture = architecture;
        this.startedAt = startedAt; this.completedAt = OffsetDateTime.now();
    }

    public UUID getId() { return id; }
    public UUID getChequeId() { return chequeId; }
    public int getRunNumber() { return runNumber; }
    public String getStatus() { return status; }
    public String getArchitecture() { return architecture; }
    public String getImageSha256() { return imageSha256; }
    public String getSharedDetection() { return sharedDetection; }
    public Integer getProcessingMs() { return processingMs; }
    public UUID getRequestedBy() { return requestedBy; }
    public OffsetDateTime getStartedAt() { return startedAt; }
    public OffsetDateTime getCompletedAt() { return completedAt; }
    public String getErrorCode() { return errorCode; }
}
