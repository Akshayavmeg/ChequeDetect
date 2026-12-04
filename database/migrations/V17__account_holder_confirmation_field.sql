-- Eight-field validation: the account holder name becomes an operator-entered field (the OCR service does not extract it).
-- Widens the allowed field list of cheque_field_confirmations only. No data is read, changed or deleted; V1-V16 are untouched.
ALTER TABLE cheque_field_confirmations DROP CONSTRAINT cheque_field_confirmations_field_check;
ALTER TABLE cheque_field_confirmations ADD CONSTRAINT cheque_field_confirmations_field_check
    CHECK (field IN ('ACCOUNT_NUMBER', 'PAYEE_NAME', 'CHEQUE_DATE', 'EXPECTED_PAYEE', 'AMOUNT', 'AMOUNT_WORDS', 'BANK_NAME', 'CHEQUE_NUMBER', 'IFSC', 'ACCOUNT_HOLDER_NAME'));
