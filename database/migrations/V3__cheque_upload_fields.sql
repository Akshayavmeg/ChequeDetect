-- M2 Cheque Upload. A freshly uploaded cheque has no cheque number and no resolved
-- account yet: OCR (M3) and banking validation (M4) fill those in later. V1 stays untouched.
-- The (account_id, cheque_number) unique constraint keeps working: Postgres allows many NULLs.

ALTER TABLE cheques ALTER COLUMN cheque_number DROP NOT NULL;
ALTER TABLE cheques ALTER COLUMN account_id DROP NOT NULL;

ALTER TABLE cheques ADD COLUMN original_filename VARCHAR(255);
ALTER TABLE cheques ADD COLUMN content_type      VARCHAR(100);
ALTER TABLE cheques ADD COLUMN file_size_bytes   BIGINT;
-- Exact SHA-256 of the uploaded bytes. image_hash stays reserved for the perceptual hash (M5).
ALTER TABLE cheques ADD COLUMN file_sha256       VARCHAR(64);

CREATE INDEX idx_cheques_uploaded_at ON cheques (uploaded_at DESC);
