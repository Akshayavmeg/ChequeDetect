-- M7 Stage 1: AMOUNT becomes an operator-confirmable field (design: docs/M7-ANOMALY-DESIGN.md, Stage 0 report A-1..A-4).
-- Only widens the allowed field list of cheque_field_confirmations. No data is read, changed or deleted, and V1-V8 are untouched.
-- The confirmed amount lives in the existing confirmed_value text column as a canonical 2-decimal string; the OCR snapshot columns are unchanged.
ALTER TABLE cheque_field_confirmations DROP CONSTRAINT cheque_field_confirmations_field_check;
ALTER TABLE cheque_field_confirmations ADD CONSTRAINT cheque_field_confirmations_field_check
    CHECK (field IN ('ACCOUNT_NUMBER', 'PAYEE_NAME', 'CHEQUE_DATE', 'EXPECTED_PAYEE', 'AMOUNT'));
