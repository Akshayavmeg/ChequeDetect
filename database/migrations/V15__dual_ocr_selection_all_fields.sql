-- Dual-OCR selections may record any of the eight correctable extraction fields (V14 widened cheque_field_confirmations; this widens the selection log to match).
-- Only the allowed field list changes. No data is read, changed or deleted.
ALTER TABLE dual_ocr_selections DROP CONSTRAINT dual_ocr_selections_field_check;
ALTER TABLE dual_ocr_selections ADD CONSTRAINT dual_ocr_selections_field_check
    CHECK (field IN ('ACCOUNT_NUMBER', 'PAYEE_NAME', 'CHEQUE_DATE', 'EXPECTED_PAYEE', 'AMOUNT', 'AMOUNT_WORDS', 'BANK_NAME', 'CHEQUE_NUMBER', 'IFSC'));
