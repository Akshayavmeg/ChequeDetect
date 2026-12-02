-- A reviewer may record APPROVED or REJECTED as the outcome of a manual review case. Only widens the allowed outcome list; no data is read, changed or deleted.
ALTER TABLE manual_review_cases DROP CONSTRAINT manual_review_cases_outcome_check;
ALTER TABLE manual_review_cases ADD CONSTRAINT manual_review_cases_outcome_check
    CHECK (outcome IN ('REVIEWED_NO_CONCERN', 'CONCERN_RECORDED', 'ESCALATED', 'UNRESOLVED_DISPUTED', 'APPROVED', 'REJECTED'));
