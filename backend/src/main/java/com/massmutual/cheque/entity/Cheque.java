package com.massmutual.cheque.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.SQLRestriction;

/** Maps what upload (M2) and OCR processing state (M4) need. Validation columns are mapped by their own milestones. */
/** A deleted cheque (deleted_at set by its uploader) is invisible to every query on this entity: lists, lookups, OCR, validation, fraud, funds and reports all behave as "not found". The row and its audit trail are kept. */
@Entity
@Table(name = "cheques")
@SQLRestriction("deleted_at IS NULL")
public class Cheque {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "uploaded_by", nullable = false, updatable = false)
    private User uploadedBy;

    @Column(name = "image_path", nullable = false, updatable = false)
    private String imagePath;

    @Column(name = "original_filename")
    private String originalFilename;

    @Column(name = "content_type")
    private String contentType;

    @Column(name = "file_size_bytes")
    private Long fileSizeBytes;

    @Column(name = "file_sha256")
    private String fileSha256;

    @Column(nullable = false)
    private String status;

    /** Set when an OCR run claims the cheque; used to prevent duplicate runs and to detect a stuck one. */
    @Column(name = "ocr_started_at")
    private OffsetDateTime ocrStartedAt;

    @CreationTimestamp
    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private OffsetDateTime uploadedAt;

    protected Cheque() {
        // JPA
    }

    public Cheque(
            User uploadedBy,
            String imagePath,
            String originalFilename,
            String contentType,
            long fileSizeBytes,
            String fileSha256) {
        this.uploadedBy = uploadedBy;
        this.imagePath = imagePath;
        this.originalFilename = originalFilename;
        this.contentType = contentType;
        this.fileSizeBytes = fileSizeBytes;
        this.fileSha256 = fileSha256;
        this.status = "UPLOADED";
    }

    public UUID getId() { return id; }
    public User getUploadedBy() { return uploadedBy; }
    public String getImagePath() { return imagePath; }
    public String getOriginalFilename() { return originalFilename; }
    public String getContentType() { return contentType; }
    public Long getFileSizeBytes() { return fileSizeBytes; }
    public String getFileSha256() { return fileSha256; }
    public String getStatus() { return status; }
    public OffsetDateTime getUploadedAt() { return uploadedAt; }
    public OffsetDateTime getOcrStartedAt() { return ocrStartedAt; }

    @Column(name = "deleted_at", insertable = false, updatable = false) private OffsetDateTime deletedAt;
    public OffsetDateTime getDeletedAt() { return deletedAt; }
    @Column(name = "deleted_by", insertable = false, updatable = false) private UUID deletedBy;
    @Column(name = "deletion_reason", insertable = false, updatable = false, length = 500) private String deletionReason;
    public UUID getDeletedBy() { return deletedBy; }
    public String getDeletionReason() { return deletionReason; }
}
