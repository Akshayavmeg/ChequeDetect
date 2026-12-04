-- 1. Mock reference balance (NOT a bank-confirmed balance), imported from the reference workbook's "balance" column. Additive.
ALTER TABLE reference_cheque_records ADD COLUMN balance NUMERIC(18,2);

-- 2. Global soft deletion of a cheque by the Operator who uploaded it. Nothing is physically deleted; the audit trail stays.
ALTER TABLE cheques ADD COLUMN deleted_at TIMESTAMPTZ;
ALTER TABLE cheques ADD COLUMN deleted_by UUID REFERENCES users (id);
ALTER TABLE cheques ADD COLUMN deletion_reason VARCHAR(500);
CREATE INDEX idx_cheques_deleted_at ON cheques (deleted_at);

-- 3. Immutable assessment report snapshots submitted by the Operator (one row per submission; never updated).
CREATE TABLE assessment_reports (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cheque_id        UUID NOT NULL REFERENCES cheques (id),
    case_id          UUID REFERENCES manual_review_cases (id),
    version          INT  NOT NULL,
    submitted_by     UUID NOT NULL REFERENCES users (id),
    submitted_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    operator_comment VARCHAR(2000),
    snapshot         TEXT NOT NULL,
    CONSTRAINT uq_assessment_report_version UNIQUE (cheque_id, version)
);
CREATE INDEX idx_assessment_reports_cheque ON assessment_reports (cheque_id);

-- 4. A reviewer may also return a case to the Operator for correction.
ALTER TABLE manual_review_cases DROP CONSTRAINT manual_review_cases_outcome_check;
ALTER TABLE manual_review_cases ADD CONSTRAINT manual_review_cases_outcome_check
    CHECK (outcome IN ('REVIEWED_NO_CONCERN', 'CONCERN_RECORDED', 'ESCALATED', 'UNRESOLVED_DISPUTED', 'APPROVED', 'REJECTED', 'RETURNED_FOR_CORRECTION'));
