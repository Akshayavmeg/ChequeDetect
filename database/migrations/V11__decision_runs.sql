-- M8 Risk Scoring and Decision Engine (additive; V1-V10 and the legacy risk_scores / manual_reviews tables are untouched).
-- decision_runs is APPEND-ONLY: a row is inserted once, complete. It records a RECOMMENDATION for a person (never an action), with the exact inputs,
-- policy version and configuration hash needed to explain it later. It stores ids, codes and versions only: no cheque values, OCR text, account
-- numbers, payee names, numeric score or probability. See docs/M8-RISK-DECISION-DESIGN.md.
CREATE TABLE decision_runs (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id           UUID NOT NULL REFERENCES cheques (id) ON DELETE CASCADE,
    run_number          INT NOT NULL,
    status              VARCHAR(20) NOT NULL CHECK (status IN ('COMPLETED', 'FAILED')),
    recommendation      VARCHAR(20) CHECK (recommendation IN ('APPROVE', 'MANUAL_REVIEW', 'REJECT')),
    risk_category       VARCHAR(30) CHECK (risk_category IN ('BLOCKED', 'HIGH_CONCERN', 'ELEVATED_CONCERN', 'NOT_ASSESSABLE', 'NO_CONCERN_IDENTIFIED')),
    deciding_gate       VARCHAR(5),
    decision_mode       VARCHAR(30) NOT NULL CHECK (decision_mode = 'RECOMMENDATION_ONLY'),
    policy_version      VARCHAR(60) NOT NULL,
    policy_config_hash  VARCHAR(64) NOT NULL,
    engine_version      VARCHAR(30) NOT NULL,
    m5_run_id           UUID REFERENCES validation_runs (id) ON DELETE SET NULL,
    fraud_run_id        UUID REFERENCES fraud_analysis_runs (id) ON DELETE SET NULL,
    inputs_snapshot     JSONB,
    reasons             JSONB,
    evidence_status     JSONB,
    limitations         JSONB,
    requested_by        UUID REFERENCES users (id),
    started_at          TIMESTAMPTZ NOT NULL,
    completed_at        TIMESTAMPTZ,
    error_code          VARCHAR(50),
    CONSTRAINT uq_decision_run_number UNIQUE (cheque_id, run_number),
    CONSTRAINT ck_decision_run_completed CHECK ((status = 'COMPLETED') = (recommendation IS NOT NULL AND risk_category IS NOT NULL))
);
CREATE INDEX idx_decision_runs_cheque ON decision_runs (cheque_id, run_number DESC);
