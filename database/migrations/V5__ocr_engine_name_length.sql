-- M4: the V1 column (VARCHAR(30)) is too short for descriptive engine identifiers such as
-- 'paddleocr-ppocrv5-mobile-standard'. Widening a VARCHAR is lossless; no data is touched.
ALTER TABLE ocr_extractions ALTER COLUMN engine_used TYPE VARCHAR(60);
