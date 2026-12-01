package com.massmutual.cheque.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One operator action on one field (append-only history; at most one row per cheque+field is current). Preserves the
 * original OCR reading beside the confirmed value. The ONLY table holding confirmed personal values: never log it.
 */
@Entity
@Table(name = "cheque_field_confirmations")
public class ChequeFieldConfirmation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;

    @Column(name = "cheque_id", nullable = false, updatable = false)
    private UUID chequeId;

    @Column(nullable = false, updatable = false)
    private String field;

    @Column(nullable = false, updatable = false)
    private int version;

    @Column(name = "is_current", nullable = false)
    private boolean current;

    @Column(name = "ocr_value", updatable = false)
    private String ocrValue;

    @Column(name = "ocr_confidence", updatable = false, precision = 4, scale = 3)
    private BigDecimal ocrConfidence;

    @Column(name = "ocr_field_status", updatable = false)
    private String ocrFieldStatus;

    @Column(name = "ocr_verification", updatable = false)
    private String ocrVerification;

    @Column(name = "ocr_processed_at", updatable = false)
    private OffsetDateTime ocrProcessedAt;

    @Column(name = "confirmation_status", nullable = false, updatable = false)
    private String confirmationStatus;

    @Column(name = "confirmed_value", updatable = false)
    private String confirmedValue;

    @Column(name = "confirmed_by", nullable = false, updatable = false)
    private UUID confirmedBy;

    @Column(name = "confirmed_at", nullable = false, updatable = false)
    private OffsetDateTime confirmedAt;

    protected ChequeFieldConfirmation() {
        // JPA
    }

    public ChequeFieldConfirmation(UUID chequeId, String field, int version, String ocrValue, Double ocrConfidence, String ocrFieldStatus,
            String ocrVerification, OffsetDateTime ocrProcessedAt, String status, String confirmedValue, UUID confirmedBy) {
        this.chequeId = chequeId;
        this.field = field;
        this.version = version;
        this.current = true;
        this.ocrValue = ocrValue;
        this.ocrConfidence = ocrConfidence == null ? null : BigDecimal.valueOf(ocrConfidence).setScale(3, java.math.RoundingMode.HALF_UP);
        this.ocrFieldStatus = ocrFieldStatus;
        this.ocrVerification = ocrVerification;
        this.ocrProcessedAt = ocrProcessedAt;
        this.confirmationStatus = status;
        this.confirmedValue = confirmedValue;
        this.confirmedBy = confirmedBy;
        this.confirmedAt = OffsetDateTime.now();
    }

    public void retire() { this.current = false; }

    public UUID getId() { return id; }
    public UUID getChequeId() { return chequeId; }
    public String getField() { return field; }
    public int getVersion() { return version; }
    public boolean isCurrent() { return current; }
    public String getOcrValue() { return ocrValue; }
    public Double getOcrConfidence() { return ocrConfidence == null ? null : ocrConfidence.doubleValue(); }
    public String getOcrFieldStatus() { return ocrFieldStatus; }
    public String getOcrVerification() { return ocrVerification; }
    public OffsetDateTime getOcrProcessedAt() { return ocrProcessedAt; }
    public String getConfirmationStatus() { return confirmationStatus; }
    public String getConfirmedValue() { return confirmedValue; }
    public UUID getConfirmedBy() { return confirmedBy; }
    public OffsetDateTime getConfirmedAt() { return confirmedAt; }
}
