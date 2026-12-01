-- Operator correction of all eight OCR-extracted fields: widens the allowed field list of cheque_field_confirmations.
-- Adds AMOUNT_WORDS, BANK_NAME, CHEQUE_NUMBER and IFSC. No data is read, changed or deleted; V1-V13 are untouched.
-- Root cause fixed: only five identifiers were accepted, so corrections of the other four were refused (API enum + this CHECK).
ALTER TABLE cheque_field_confirmations DROP CONSTRAINT cheque_field_confirmations_field_check;
ALTER TABLE cheque_field_confirmations ADD CONSTRAINT cheque_field_confirmations_field_check
    CHECK (field IN ('ACCOUNT_NUMBER', 'PAYEE_NAME', 'CHEQUE_DATE', 'EXPECTED_PAYEE', 'AMOUNT', 'AMOUNT_WORDS', 'BANK_NAME', 'CHEQUE_NUMBER', 'IFSC'));
