package com.massmutual.cheque.dualocr;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Which source an operator picked for a field. Records provenance only: the chosen value lives in cheque_field_confirmations (the existing workflow). Append-only. */
@Entity
@Table(name = "dual_ocr_selections")
public class DualOcrSelection {
    @Id @GeneratedValue(strategy = GenerationType.UUID) @Column(updatable = false, nullable = false) private UUID id;
    @Column(name = "run_id", nullable = false, updatable = false) private UUID runId;
    @Column(name = "cheque_id", nullable = false, updatable = false) private UUID chequeId;
    @Column(nullable = false, updatable = false) private String field;
    @Column(nullable = false, updatable = false) private String source;
    @Column(name = "confirmation_version", nullable = false, updatable = false) private int confirmationVersion;
    @Column(name = "selected_by", nullable = false, updatable = false) private UUID selectedBy;
    @Column(name = "selected_at", nullable = false, updatable = false) private OffsetDateTime selectedAt;

    protected DualOcrSelection() {}

    public DualOcrSelection(UUID runId, UUID chequeId, String field, String source, int confirmationVersion, UUID selectedBy) {
        this.runId = runId; this.chequeId = chequeId; this.field = field; this.source = source; this.confirmationVersion = confirmationVersion;
        this.selectedBy = selectedBy; this.selectedAt = OffsetDateTime.now();
    }

    public UUID getRunId() { return runId; }
    public UUID getChequeId() { return chequeId; }
    public String getField() { return field; }
    public String getSource() { return source; }
    public int getConfirmationVersion() { return confirmationVersion; }
    public UUID getSelectedBy() { return selectedBy; }
    public OffsetDateTime getSelectedAt() { return selectedAt; }
}
