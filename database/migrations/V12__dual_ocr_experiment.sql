-- Experimental Dual-OCR comparison (additive only: V1-V11 and every existing table are untouched; nothing is altered, dropped or backfilled).
-- A run stores the PP-OCRv5 baseline and the PP-OCRv6 Small candidate OUTPUTS SIDE BY SIDE, each as its own row with its own model identity. They are never merged.
-- These tables never replace ocr_extractions (the production OCR record) and never touch cheque_field_confirmations: an operator's choice goes through the
-- existing confirmation workflow, and dual_ocr_selections only records WHICH source the operator picked (no value is copied here).
-- Runs and selections are APPEND-ONLY (written once, never updated by application code). The feature ships disabled (app.ocr.dual.enabled=false).
CREATE TABLE dual_ocr_runs (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id        UUID NOT NULL REFERENCES cheques (id) ON DELETE CASCADE,
    run_number       INT NOT NULL,
    status           VARCHAR(20) NOT NULL CHECK (status IN ('COMPLETED', 'FAILED')),
    architecture     VARCHAR(40) NOT NULL,
    image_sha256     VARCHAR(64),
    shared_detection JSONB,
    processing_ms    INT,
    requested_by     UUID REFERENCES users (id),
    started_at       TIMESTAMPTZ NOT NULL,
    completed_at     TIMESTAMPTZ,
    error_code       VARCHAR(50),
    CONSTRAINT uq_dual_ocr_run_number UNIQUE (cheque_id, run_number),
    CONSTRAINT ck_dual_ocr_run_completed CHECK ((status = 'COMPLETED') = (shared_detection IS NOT NULL))
);
CREATE INDEX idx_dual_ocr_runs_cheque ON dual_ocr_runs (cheque_id, run_number DESC);

CREATE TABLE dual_ocr_results (
    id                        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id                    UUID NOT NULL REFERENCES dual_ocr_runs (id) ON DELETE CASCADE,
    role                      VARCHAR(10) NOT NULL CHECK (role IN ('BASELINE', 'CANDIDATE')),
    model_name                VARCHAR(80) NOT NULL,
    model_version             VARCHAR(300) NOT NULL,
    model_hash                VARCHAR(64) NOT NULL,
    detector_name             VARCHAR(80) NOT NULL,
    detector_hash             VARCHAR(64) NOT NULL,
    engine_used               VARCHAR(80) NOT NULL,
    payload                   JSONB NOT NULL,
    manual_review_recommended BOOLEAN NOT NULL,
    processed_at              TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_dual_ocr_result_role UNIQUE (run_id, role)
);

CREATE TABLE dual_ocr_selections (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id               UUID NOT NULL REFERENCES dual_ocr_runs (id) ON DELETE CASCADE,
    cheque_id            UUID NOT NULL REFERENCES cheques (id) ON DELETE CASCADE,
    field                VARCHAR(30) NOT NULL CHECK (field IN ('ACCOUNT_NUMBER', 'PAYEE_NAME', 'CHEQUE_DATE', 'EXPECTED_PAYEE', 'AMOUNT')),
    source               VARCHAR(10) NOT NULL CHECK (source IN ('BASELINE', 'CANDIDATE', 'MANUAL')),
    confirmation_version INT NOT NULL,
    selected_by          UUID NOT NULL REFERENCES users (id),
    selected_at          TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_dual_ocr_selections_cheque ON dual_ocr_selections (cheque_id, run_id);
