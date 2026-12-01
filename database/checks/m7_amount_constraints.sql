-- M7 Stage 1 constraint check. Run against a THROWAWAY PostgreSQL that has V1-V9 applied (never the application database):
--   psql -v ON_ERROR_STOP=1 -f database/checks/m7_amount_constraints.sql
-- Invented rows inside a transaction that is rolled back. Generic numeric values only. One PASS line per proven constraint.
BEGIN;

CREATE FUNCTION pg_temp.must_fail(label text, stmt text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    BEGIN EXECUTE stmt; EXCEPTION WHEN OTHERS THEN RAISE NOTICE 'PASS (rejected): %', label; RETURN; END;
    RAISE EXCEPTION 'FAIL: accepted but must be rejected: %', label;
END $$;

DO $$
DECLARE u uuid; c uuid;
BEGIN
    SELECT id INTO u FROM users WHERE username = 'operator.demo';
    INSERT INTO cheques (id, uploaded_by, image_path, file_sha256, status) VALUES (gen_random_uuid(), u, 'check/amt.png', repeat('c', 64), 'OCR_COMPLETED') RETURNING id INTO c;

    INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, ocr_value, ocr_confidence, ocr_field_status, ocr_verification, confirmation_status, confirmed_value, confirmed_by)
        VALUES (c, 'AMOUNT', 1, true, '1500', 0.800, 'DETECTED', 'UNVERIFIED_HEURISTIC', 'CONFIRMED_AS_READ', '1500.00', u);
    RAISE NOTICE 'PASS (accepted): an AMOUNT confirmation';

    PERFORM pg_temp.must_fail('a second current AMOUNT row for the same cheque', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (%L, 'AMOUNT', 2, true, 'CORRECTED', '9.00', %L)$f$, c, u));
    PERFORM pg_temp.must_fail('a duplicate AMOUNT version', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (%L, 'AMOUNT', 1, false, 'CORRECTED', '9.00', %L)$f$, c, u));
    PERFORM pg_temp.must_fail('MARKED_UNREADABLE AMOUNT that carries a value', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (%L, 'AMOUNT', 3, false, 'MARKED_UNREADABLE', '9.00', %L)$f$, c, u));
    PERFORM pg_temp.must_fail('a confirmed AMOUNT without a value', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (%L, 'AMOUNT', 3, false, 'CORRECTED', NULL, %L)$f$, c, u));
    PERFORM pg_temp.must_fail('lower-case field name', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (%L, 'amount', 1, true, 'CORRECTED', '9.00', %L)$f$, c, u));
    PERFORM pg_temp.must_fail('an unknown field name', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (%L, 'AMOUNT_WORDS', 1, true, 'CORRECTED', '9.00', %L)$f$, c, u));

    UPDATE cheque_field_confirmations SET is_current = false WHERE cheque_id = c AND field = 'AMOUNT';
    INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (c, 'AMOUNT', 2, true, 'CORRECTED', '1750.50', u);
    RAISE NOTICE 'PASS (accepted): a new AMOUNT version once the previous one is retired';

    INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (c, 'ACCOUNT_NUMBER', 1, true, 'CORRECTED', '999900000001', u);
    INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (c, 'PAYEE_NAME', 1, true, 'CORRECTED', 'Test Payee Alpha', u);
    INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (c, 'CHEQUE_DATE', 1, true, 'CORRECTED', '2026-11-20', u);
    INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (c, 'EXPECTED_PAYEE', 1, true, 'CORRECTED', 'Test Payee Alpha', u);
    RAISE NOTICE 'PASS (accepted): the four original fields still work';

    -- amount lives in the existing text column; no currency column and no amount table were added
    IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_name = 'cheque_field_confirmations' AND column_name ILIKE '%currency%') THEN RAISE EXCEPTION 'FAIL: a currency column exists'; END IF;
    RAISE NOTICE 'PASS: no currency column';
END $$;

ROLLBACK;
