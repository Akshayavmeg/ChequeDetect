-- M9 manual review workflow + operator-confirmed field absence (additive: V1-V12 and every existing table, including the legacy manual_reviews table, are untouched).
-- manual_review_cases: one case per review of a cheque (a cheque has at most ONE open case). Recording an outcome only records the reviewer's assessment: it triggers NO payment, approval,
-- rejection or account action anywhere. manual_review_events is APPEND-ONLY history (stores codes, ids and short notes; never cheque values in the audit log).
-- field_absence_confirmations: FIELD_ABSENT_CONFIRMED is set ONLY by an authorised operator (never by a detector); a row is revoked (not deleted) if the operator changes their mind.
CREATE TABLE manual_review_cases (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id              UUID NOT NULL REFERENCES cheques (id),
    case_number            INT NOT NULL,
    status                 VARCHAR(20) NOT NULL CHECK (status IN ('PENDING', 'IN_REVIEW', 'COMPLETED')),
    opened_reason          VARCHAR(40) NOT NULL CHECK (opened_reason IN ('OPERATOR_REFERRAL', 'REVIEWER_OPENED', 'VALIDATION_FLAG', 'DECISION_RECOMMENDATION', 'OCR_REVIEW_RECOMMENDED', 'OTHER')),
    opened_by              UUID NOT NULL REFERENCES users (id),
    opened_at              TIMESTAMPTZ NOT NULL,
    assigned_to            UUID REFERENCES users (id),
    assigned_at            TIMESTAMPTZ,
    completed_by           UUID REFERENCES users (id),
    completed_at           TIMESTAMPTZ,
    outcome                VARCHAR(30) CHECK (outcome IN ('REVIEWED_NO_CONCERN', 'CONCERN_RECORDED', 'ESCALATED', 'UNRESOLVED_DISPUTED')),
    outcome_comment        VARCHAR(1000),
    evidence_at_completion JSONB,
    version                INT NOT NULL DEFAULT 0,
    CONSTRAINT uq_review_case_number UNIQUE (cheque_id, case_number),
    CONSTRAINT ck_review_completed CHECK ((status = 'COMPLETED') = (outcome IS NOT NULL AND completed_by IS NOT NULL AND completed_at IS NOT NULL)),
    CONSTRAINT ck_review_in_review CHECK (status <> 'IN_REVIEW' OR assigned_to IS NOT NULL)
);
CREATE UNIQUE INDEX uq_review_one_open_case ON manual_review_cases (cheque_id) WHERE status <> 'COMPLETED';
CREATE INDEX idx_review_cases_status ON manual_review_cases (status, opened_at);

CREATE TABLE manual_review_events (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    case_id    UUID NOT NULL REFERENCES manual_review_cases (id),
    cheque_id  UUID NOT NULL REFERENCES cheques (id),
    event_type VARCHAR(30) NOT NULL CHECK (event_type IN ('OPENED', 'CLAIMED', 'RELEASED', 'NOTE', 'FIELD_DISPUTED', 'FIELD_DISPUTE_RESOLVED', 'ASSIGNED', 'COMPLETED')),
    actor_id   UUID NOT NULL REFERENCES users (id),
    created_at TIMESTAMPTZ NOT NULL,
    detail     JSONB
);
CREATE INDEX idx_review_events_case ON manual_review_events (case_id, created_at);

CREATE TABLE field_absence_confirmations (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id         UUID NOT NULL REFERENCES cheques (id),
    field_class       VARCHAR(30) NOT NULL CHECK (field_class IN ('bank_name', 'cheque_number', 'date', 'payee', 'amount_figures', 'amount_words', 'ifsc', 'account_number')),
    detection_run_ref UUID NOT NULL,
    confirmed_by      UUID NOT NULL REFERENCES users (id),
    confirmed_at      TIMESTAMPTZ NOT NULL,
    evidence_note     VARCHAR(500) NOT NULL,
    revoked_by        UUID REFERENCES users (id),
    revoked_at        TIMESTAMPTZ,
    CONSTRAINT ck_absence_revoked CHECK ((revoked_by IS NULL) = (revoked_at IS NULL))
);
CREATE UNIQUE INDEX uq_absence_one_active ON field_absence_confirmations (cheque_id, field_class) WHERE revoked_at IS NULL;
