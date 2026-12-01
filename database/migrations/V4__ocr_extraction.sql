-- M4 OCR. Additive only: V1 and V3 are untouched, no existing column is altered or dropped.
-- cheques.status gains OCR_PROCESSING / OCR_COMPLETED / OCR_FAILED (free text column, no constraint to change).
-- ocr_started_at is the claim timestamp used to prevent duplicate processing and to detect a stuck run.
ALTER TABLE cheques ADD COLUMN ocr_started_at TIMESTAMPTZ;

-- ocr_extractions (V1) already has cheque_id UNIQUE, engine_used, raw_ocr_payload JSONB and processed_at.
ALTER TABLE ocr_extractions ADD COLUMN error_code VARCHAR(50);
ALTER TABLE ocr_extractions ADD COLUMN manual_review_recommended BOOLEAN;
