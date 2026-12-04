-- How a historical record was matched (EXACT, SAME_CHEQUE_REFERENCE, DUPLICATE_CANDIDATE, ...). Nullable: non-historical rows and all existing rows keep NULL.
-- Additive only: no data is read, changed or deleted; V1-V19 are untouched.
ALTER TABLE field_validation_results ADD COLUMN match_type VARCHAR(30);
