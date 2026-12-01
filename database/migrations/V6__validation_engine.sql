-- M5 Validation engine. Additive only: V1-V5 are untouched and no existing column or row is altered.
-- Holds operator confirmations of OCR-read fields, validation run history and per-rule results.
-- Runs/results store codes, scores, booleans, opaque ids and references only - never account numbers, names or dates.
-- cheque_field_confirmations is the ONLY table that stores confirmed personal values (design section 7.1).

CREATE TABLE cheque_field_confirmations (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id            UUID NOT NULL REFERENCES cheques (id),
    field                VARCHAR(20) NOT NULL CHECK (field IN ('ACCOUNT_NUMBER', 'PAYEE_NAME', 'CHEQUE_DATE', 'EXPECTED_PAYEE')),
    version              INT NOT NULL,
    is_current           BOOLEAN NOT NULL,
    -- original OCR snapshot at the moment of the action (NULL for EXPECTED_PAYEE or when OCR read nothing)
    ocr_value            TEXT,
    ocr_confidence       NUMERIC(4, 3),
    ocr_field_status     VARCHAR(20),
    ocr_verification     VARCHAR(30),
    ocr_processed_at     TIMESTAMPTZ,
    confirmation_status  VARCHAR(20) NOT NULL CHECK (confirmation_status IN ('CONFIRMED_AS_READ', 'CORRECTED', 'MARKED_UNREADABLE')),
    confirmed_value      TEXT,
    confirmed_by         UUID NOT NULL REFERENCES users (id),
    confirmed_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_confirmation_version UNIQUE (cheque_id, field, version),
    CONSTRAINT ck_confirmed_value CHECK ((confirmation_status = 'MARKED_UNREADABLE') = (confirmed_value IS NULL))
);
CREATE UNIQUE INDEX uq_confirmation_current ON cheque_field_confirmations (cheque_id, field) WHERE is_current;

CREATE TABLE validation_runs (
    id                              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id                       UUID NOT NULL REFERENCES cheques (id),
    run_number                      INT NOT NULL,
    status                          VARCHAR(20) NOT NULL CHECK (status IN ('COMPLETED', 'FAILED')),
    overall                         VARCHAR(30),
    critical_failure                BOOLEAN NOT NULL DEFAULT FALSE,
    manual_review_required          BOOLEAN NOT NULL DEFAULT FALSE,
    banking_source                  VARCHAR(20),
    rules_version                   VARCHAR(20) NOT NULL,
    date_policy_id                  VARCHAR(40),
    date_policy_status              VARCHAR(30),
    ocr_processed_at                TIMESTAMPTZ,
    inputs_snapshot                 JSONB,
    resolved_account_ref            VARCHAR(64),
    resolved_cheque_number          VARCHAR(20),
    resolved_bank_code              CHAR(4),
    resolved_cheque_number_reliable BOOLEAN NOT NULL DEFAULT FALSE,
    requested_by                    UUID REFERENCES users (id),
    started_at                      TIMESTAMPTZ,
    completed_at                    TIMESTAMPTZ,
    CONSTRAINT uq_validation_run_number UNIQUE (cheque_id, run_number)
);
CREATE INDEX idx_validation_runs_reference ON validation_runs (resolved_bank_code, resolved_account_ref, resolved_cheque_number)
    WHERE status = 'COMPLETED' AND resolved_cheque_number_reliable;
CREATE INDEX idx_validation_runs_cheque ON validation_runs (cheque_id, run_number DESC);

CREATE TABLE validation_results (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id         UUID NOT NULL REFERENCES validation_runs (id) ON DELETE CASCADE,
    rule           VARCHAR(30) NOT NULL,
    outcome        VARCHAR(20) NOT NULL CHECK (outcome IN ('PASS', 'FAIL', 'INCONCLUSIVE', 'NOT_APPLICABLE', 'ERROR')),
    severity       VARCHAR(10) NOT NULL CHECK (severity IN ('INFO', 'WARNING', 'CRITICAL')),
    manual_review  BOOLEAN NOT NULL,
    codes          JSONB NOT NULL,
    evidence       JSONB NOT NULL,
    policy         JSONB,
    refs           JSONB,
    detail         JSONB,
    CONSTRAINT uq_validation_result_rule UNIQUE (run_id, rule)
);

-- exact-file duplicate lookup (design 5.5 check a)
CREATE INDEX idx_cheques_file_sha256 ON cheques (file_sha256);
