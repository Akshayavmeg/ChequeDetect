-- M6 Fraud analysis (evidence register). Additive only: V1-V7 and the legacy fraud_analyses / risk_scores /
-- manual_reviews tables are untouched and stay unused. Append-only run history.
-- Findings are investigation indicators and deterministic facts, never a fraud verdict or probability.
-- No derived images, fingerprints or signature data are stored (overlays are drawn in the browser; near-duplicate and
-- signature comparison are disabled). Rows follow their source cheque: ON DELETE CASCADE.
-- Retention (90 days for any future derived artifacts) and encryption at rest require MassMutual compliance confirmation.

CREATE TABLE fraud_analysis_runs (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id              UUID NOT NULL REFERENCES cheques (id) ON DELETE CASCADE,
    run_number             INT NOT NULL,
    status                 VARCHAR(20) NOT NULL CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED')),
    requested_by           UUID REFERENCES users (id),
    started_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at           TIMESTAMPTZ,
    rules_version          VARCHAR(20) NOT NULL,
    config_hash            VARCHAR(64),
    ocr_processed_at       TIMESTAMPTZ,
    m5_run_id              UUID REFERENCES validation_runs (id) ON DELETE SET NULL,
    review_priority        VARCHAR(20) CHECK (review_priority IN ('NONE_RAISED', 'ELEVATED', 'HIGH')),
    priority_contributions JSONB,
    modules_not_assessed   JSONB,
    context                JSONB,
    error_code             VARCHAR(50),
    CONSTRAINT uq_fraud_run_number UNIQUE (cheque_id, run_number),
    CONSTRAINT ck_fraud_run_completed CHECK ((status = 'COMPLETED') = (review_priority IS NOT NULL))
);
-- at most one analysis running per cheque (duplicate/conflicting runs are refused by the database as well)
CREATE UNIQUE INDEX uq_fraud_run_active ON fraud_analysis_runs (cheque_id) WHERE status = 'RUNNING';
CREATE INDEX idx_fraud_runs_cheque ON fraud_analysis_runs (cheque_id, run_number DESC);

CREATE TABLE fraud_module_results (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id         UUID NOT NULL REFERENCES fraud_analysis_runs (id) ON DELETE CASCADE,
    module         VARCHAR(20) NOT NULL CHECK (module IN ('TAMPERING', 'DUPLICATE', 'SIGNATURE', 'PATTERNS')),
    status         VARCHAR(20) NOT NULL CHECK (status IN ('COMPLETED', 'INCONCLUSIVE', 'NOT_ASSESSED', 'ERROR')),
    reason_code    VARCHAR(60),
    duration_ms    INT,
    module_version VARCHAR(30),
    limitations    JSONB,
    measurements   JSONB,
    CONSTRAINT uq_fraud_module_per_run UNIQUE (run_id, module)
);

CREATE TABLE fraud_findings (
    id        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id    UUID NOT NULL REFERENCES fraud_analysis_runs (id) ON DELETE CASCADE,
    module    VARCHAR(20) NOT NULL CHECK (module IN ('TAMPERING', 'DUPLICATE', 'SIGNATURE', 'PATTERNS')),
    tier      VARCHAR(25) NOT NULL CHECK (tier IN ('VERIFIED_FINDING', 'SUSPICIOUS_INDICATOR', 'INCONCLUSIVE')),
    code      VARCHAR(60) NOT NULL,
    strength  VARCHAR(10) CHECK (strength IN ('WEAK', 'MODERATE', 'STRONG')),
    evidence  JSONB NOT NULL,
    regions   JSONB,
    refs      JSONB,
    detail    JSONB,
    -- only indicators carry an (ordinal, uncalibrated) strength; facts and inconclusive results never do
    CONSTRAINT ck_fraud_strength_only_indicators CHECK ((tier = 'SUSPICIOUS_INDICATOR') = (strength IS NOT NULL))
);
CREATE INDEX idx_fraud_findings_run ON fraud_findings (run_id);
