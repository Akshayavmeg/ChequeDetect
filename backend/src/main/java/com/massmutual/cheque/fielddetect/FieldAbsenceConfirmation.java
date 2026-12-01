package com.massmutual.cheque.fielddetect;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

/** FIELD_ABSENT_CONFIRMED: set ONLY by an authorised operator, never by the detector. Revoked, never deleted. */
@Entity
@Table(name = "field_absence_confirmations")
public class FieldAbsenceConfirmation {
    @Id @GeneratedValue(strategy = GenerationType.UUID) @Column(updatable = false, nullable = false) private UUID id;
    @Column(name = "cheque_id", nullable = false, updatable = false) private UUID chequeId;
    @Column(name = "field_class", nullable = false, updatable = false) private String fieldClass;
    @Column(name = "detection_run_ref", nullable = false, updatable = false) private UUID detectionRunRef;
    @Column(name = "confirmed_by", nullable = false, updatable = false) private UUID confirmedBy;
    @Column(name = "confirmed_at", nullable = false, updatable = false) private OffsetDateTime confirmedAt;
    @Column(name = "evidence_note", nullable = false, updatable = false) private String evidenceNote;
    @Column(name = "revoked_by") private UUID revokedBy;
    @Column(name = "revoked_at") private OffsetDateTime revokedAt;

    protected FieldAbsenceConfirmation() {}

    public FieldAbsenceConfirmation(UUID chequeId, String fieldClass, UUID detectionRunRef, UUID confirmedBy, String note) {
        this.chequeId = chequeId; this.fieldClass = fieldClass; this.detectionRunRef = detectionRunRef; this.confirmedBy = confirmedBy; this.evidenceNote = note; this.confirmedAt = OffsetDateTime.now();
    }

    void revoke(UUID by) { this.revokedBy = by; this.revokedAt = OffsetDateTime.now(); }

    public UUID getChequeId() { return chequeId; }
    public String getFieldClass() { return fieldClass; }
    public UUID getDetectionRunRef() { return detectionRunRef; }
    public UUID getConfirmedBy() { return confirmedBy; }
    public OffsetDateTime getConfirmedAt() { return confirmedAt; }
    public String getEvidenceNote() { return evidenceNote; }
    public OffsetDateTime getRevokedAt() { return revokedAt; }
}
