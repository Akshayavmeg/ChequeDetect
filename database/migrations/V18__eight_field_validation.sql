-- Eight-field validation (M5). Additive only: nothing existing is altered.
-- reference_cheque_records: historical cheque references imported from a dataset. Every row keeps its provenance. The 112-cheque workbook is
--   VISUAL_TRANSCRIPTION (an AI reading of images): NOT bank-verified, NOT an authorized banking database, NOT ground truth.
--   Values that were UNCERTAIN / NOT_VISIBLE / bracket-annotated in the source are stored as NULL here and listed in uncertain_fields,
--   so they can never act as a confirmed reference. source_row keeps the original cells unchanged.
-- field_validation_runs / field_validation_results: append-only history of the eight-field comparison (one run per distinct outcome).
CREATE TABLE reference_cheque_records (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    source_dataset    VARCHAR(60)  NOT NULL,
    source_filename   VARCHAR(120) NOT NULL,
    dataset_split     VARCHAR(20)  NOT NULL CHECK (dataset_split IN ('DEVELOPMENT', 'SEALED_TEST', 'NOT_APPLICABLE')),
    provenance        VARCHAR(30)  NOT NULL CHECK (provenance IN ('BANK_VERIFIED', 'OPERATOR_CONFIRMED', 'VISUAL_TRANSCRIPTION', 'OCR_UNVERIFIED')),
    account_holder    VARCHAR(120),
    account_number    VARCHAR(30),
    payee_name        VARCHAR(160),
    amount_figures    VARCHAR(60),
    amount_words      VARCHAR(300),
    cheque_date       VARCHAR(20),
    cheque_number     VARCHAR(20),
    bank_name         VARCHAR(80),
    ifsc              VARCHAR(11),
    extraction_status VARCHAR(40),
    uncertain_fields  VARCHAR(400),
    source_row        TEXT NOT NULL,
    imported_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_reference_record UNIQUE (source_dataset, source_filename)
);
CREATE INDEX idx_reference_account_cheque ON reference_cheque_records (account_number, cheque_number);
CREATE INDEX idx_reference_cheque_number ON reference_cheque_records (cheque_number);

CREATE TABLE field_validation_runs (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id      UUID NOT NULL REFERENCES cheques (id),
    run_number     INT NOT NULL,
    validated_at   TIMESTAMPTZ NOT NULL,
    requested_by   UUID REFERENCES users (id),
    banking_source VARCHAR(20),
    result_hash    VARCHAR(64) NOT NULL,
    CONSTRAINT uq_field_validation_run UNIQUE (cheque_id, run_number)
);
CREATE INDEX idx_field_validation_runs_cheque ON field_validation_runs (cheque_id, run_number DESC);

CREATE TABLE field_validation_results (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id               UUID NOT NULL REFERENCES field_validation_runs (id) ON DELETE CASCADE,
    ord                  INT NOT NULL,
    code                 VARCHAR(30) NOT NULL,
    group_code           VARCHAR(20) NOT NULL,
    priority             VARCHAR(10) NOT NULL,
    label                VARCHAR(60) NOT NULL,
    extracted_value      TEXT,
    extracted_basis      VARCHAR(60),
    reference_value      TEXT,
    normalized_value     TEXT,
    reference_source     VARCHAR(160),
    reference_provenance VARCHAR(30) NOT NULL,
    result               VARCHAR(20) NOT NULL CHECK (result IN ('MATCH', 'MISMATCH', 'PARTIAL_MATCH', 'INCONCLUSIVE', 'NOT_AVAILABLE', 'NOT_APPLICABLE', 'NOT_ASSESSED')),
    explanation          TEXT NOT NULL,
    CONSTRAINT uq_field_validation_code UNIQUE (run_id, code)
);
