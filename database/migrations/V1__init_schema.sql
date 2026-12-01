-- Initial schema per docs/database-design.md. Matches the approved ERD exactly.
-- M1 only reads/writes `users`; the remaining tables are created now so later
-- milestones (M2-M10) don't need structural migrations, only application code.

CREATE EXTENSION IF NOT EXISTS "pgcrypto";

CREATE TABLE users (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    username        VARCHAR(100) NOT NULL UNIQUE,
    email           VARCHAR(255) NOT NULL UNIQUE,
    password_hash   VARCHAR(255) NOT NULL,
    role            VARCHAR(20) NOT NULL CHECK (role IN ('ADMIN', 'OPERATOR', 'REVIEWER')),
    is_active       BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE bank_accounts (
    id                          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    account_number              VARCHAR(34) NOT NULL UNIQUE,
    routing_number              VARCHAR(9) NOT NULL,
    account_holder_name         VARCHAR(255) NOT NULL,
    account_type                VARCHAR(20) NOT NULL,
    balance                     NUMERIC(12, 2) NOT NULL DEFAULT 0,
    status                      VARCHAR(20) NOT NULL CHECK (status IN ('ACTIVE', 'CLOSED', 'FROZEN')),
    reference_signature_path    VARCHAR(500),
    opened_date                 DATE NOT NULL
);

CREATE TABLE cheques (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_number   VARCHAR(20) NOT NULL,
    account_id      UUID NOT NULL REFERENCES bank_accounts (id),
    uploaded_by     UUID NOT NULL REFERENCES users (id),
    payee_name      VARCHAR(255),
    amount          NUMERIC(12, 2),
    cheque_date     DATE,
    image_path      VARCHAR(500) NOT NULL,
    image_hash      VARCHAR(100),
    status          VARCHAR(30) NOT NULL DEFAULT 'UPLOADED',
    uploaded_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_cheques_account_number UNIQUE (account_id, cheque_number)
);

CREATE INDEX idx_cheques_image_hash ON cheques (image_hash);
CREATE INDEX idx_cheques_status ON cheques (status);

CREATE TABLE ocr_extractions (
    id                              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id                       UUID NOT NULL UNIQUE REFERENCES cheques (id),
    payee_name_raw                  VARCHAR(255),
    payee_name_confidence           NUMERIC(4, 3),
    amount_numeric_raw               NUMERIC(12, 2),
    amount_numeric_confidence        NUMERIC(4, 3),
    amount_words_raw                VARCHAR(255),
    amount_words_confidence          NUMERIC(4, 3),
    cheque_date_raw                  DATE,
    cheque_date_confidence            NUMERIC(4, 3),
    account_number_raw               VARCHAR(34),
    account_number_confidence        NUMERIC(4, 3),
    routing_number_raw               VARCHAR(9),
    routing_number_confidence        NUMERIC(4, 3),
    engine_used                     VARCHAR(30),
    raw_ocr_payload                  JSONB,
    processed_at                     TIMESTAMPTZ
);

CREATE TABLE fraud_analyses (
    id                          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id                   UUID NOT NULL UNIQUE REFERENCES cheques (id),
    exact_duplicate_found        BOOLEAN NOT NULL DEFAULT FALSE,
    near_duplicate_image_found    BOOLEAN NOT NULL DEFAULT FALSE,
    tampering_score              NUMERIC(4, 3),
    signature_similarity_score    NUMERIC(4, 3),
    anomaly_score                NUMERIC(4, 3),
    findings                    JSONB,
    analyzed_at                  TIMESTAMPTZ
);

CREATE TABLE risk_scores (
    id                              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id                       UUID NOT NULL UNIQUE REFERENCES cheques (id),
    ocr_confidence_score             NUMERIC(4, 3),
    validation_score                NUMERIC(4, 3),
    fraud_score                     NUMERIC(4, 3),
    composite_risk_score             NUMERIC(4, 3),
    decision                        VARCHAR(20) CHECK (decision IN ('APPROVED', 'MANUAL_REVIEW', 'REJECTED')),
    critical_validation_failure      BOOLEAN NOT NULL DEFAULT FALSE,
    decision_reasons                JSONB,
    scored_at                       TIMESTAMPTZ
);

CREATE TABLE manual_reviews (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id       UUID NOT NULL REFERENCES cheques (id),
    reviewer_id     UUID NOT NULL REFERENCES users (id),
    decision        VARCHAR(20) NOT NULL CHECK (decision IN ('APPROVED', 'REJECTED', 'ESCALATED')),
    comments        TEXT,
    reviewed_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE audit_logs (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    entity_type     VARCHAR(30) NOT NULL,
    entity_id       UUID NOT NULL,
    action          VARCHAR(50) NOT NULL,
    performed_by    UUID REFERENCES users (id),
    old_value       JSONB,
    new_value       JSONB,
    ip_address      VARCHAR(45),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_audit_logs_entity ON audit_logs (entity_type, entity_id);
CREATE INDEX idx_audit_logs_created_at ON audit_logs (created_at);
