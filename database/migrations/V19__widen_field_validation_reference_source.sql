-- The historical account-number check names its source cheques and the split breakdown in reference_source, which can exceed 160 characters.
-- Widening only: no data is read, changed or deleted; V1-V18 are untouched.
ALTER TABLE field_validation_results ALTER COLUMN reference_source TYPE VARCHAR(400);
