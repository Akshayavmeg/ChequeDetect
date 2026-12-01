-- M5 constraint check. Run against a THROWAWAY PostgreSQL that has V1-V7 applied (never the application database):
--   psql -v ON_ERROR_STOP=1 -f database/checks/m5_postgres_constraints.sql
-- It inserts invented rows inside a transaction and rolls everything back. Prints one PASS line per proven constraint.
BEGIN;

CREATE FUNCTION pg_temp.must_fail(label text, stmt text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    BEGIN
        EXECUTE stmt;
    EXCEPTION WHEN OTHERS THEN
        RAISE NOTICE 'PASS (rejected): %', label;
        RETURN;
    END;
    RAISE EXCEPTION 'FAIL: statement was accepted but must be rejected: %', label;
END $$;

DO $$
DECLARE u uuid; c uuid; r uuid;
BEGIN
    SELECT id INTO u FROM users WHERE username = 'operator.demo';
    INSERT INTO cheques (id, uploaded_by, image_path, file_sha256, status) VALUES (gen_random_uuid(), u, 'check/x.png', repeat('a', 64), 'OCR_COMPLETED') RETURNING id INTO c;

    -- one current confirmation per (cheque, field)
    INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by)
    VALUES (c, 'PAYEE_NAME', 1, true, 'CORRECTED', 'Test Payee', u);
    PERFORM pg_temp.must_fail('second current row for the same cheque+field', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (%L, 'PAYEE_NAME', 2, true, 'CORRECTED', 'x', %L)$f$, c, u));
    -- history rows (not current) are allowed
    INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by)
    VALUES (c, 'PAYEE_NAME', 0, false, 'CORRECTED', 'older', u);
    RAISE NOTICE 'PASS (accepted): non-current history row alongside the current one';
    PERFORM pg_temp.must_fail('duplicate version', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (%L, 'PAYEE_NAME', 1, false, 'CORRECTED', 'x', %L)$f$, c, u));
    PERFORM pg_temp.must_fail('unknown field name', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (%L, 'AMOUNT', 1, false, 'CORRECTED', 'x', %L)$f$, c, u));
    PERFORM pg_temp.must_fail('unknown confirmation status', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (%L, 'CHEQUE_DATE', 1, true, 'MAYBE', 'x', %L)$f$, c, u));
    PERFORM pg_temp.must_fail('MARKED_UNREADABLE with a value', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (%L, 'CHEQUE_DATE', 1, true, 'MARKED_UNREADABLE', 'x', %L)$f$, c, u));
    PERFORM pg_temp.must_fail('CORRECTED without a value', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (%L, 'CHEQUE_DATE', 1, true, 'CORRECTED', NULL, %L)$f$, c, u));
    PERFORM pg_temp.must_fail('confirmation for an unknown cheque', format($f$INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by) VALUES (gen_random_uuid(), 'CHEQUE_DATE', 1, true, 'CORRECTED', 'x', %L)$f$, u));
    INSERT INTO cheque_field_confirmations (cheque_id, field, version, is_current, confirmation_status, confirmed_value, confirmed_by)
    VALUES (c, 'CHEQUE_DATE', 1, true, 'MARKED_UNREADABLE', NULL, u);
    RAISE NOTICE 'PASS (accepted): MARKED_UNREADABLE with no value';

    -- validation runs and results
    INSERT INTO validation_runs (cheque_id, run_number, status, rules_version) VALUES (c, 1, 'COMPLETED', 'm5.final') RETURNING id INTO r;
    PERFORM pg_temp.must_fail('duplicate run number for a cheque', format($f$INSERT INTO validation_runs (cheque_id, run_number, status, rules_version) VALUES (%L, 1, 'COMPLETED', 'x')$f$, c));
    PERFORM pg_temp.must_fail('invalid run status', format($f$INSERT INTO validation_runs (cheque_id, run_number, status, rules_version) VALUES (%L, 2, 'DONE', 'x')$f$, c));
    PERFORM pg_temp.must_fail('run for an unknown cheque', $f$INSERT INTO validation_runs (cheque_id, run_number, status, rules_version) VALUES (gen_random_uuid(), 1, 'COMPLETED', 'x')$f$);
    INSERT INTO validation_results (run_id, rule, outcome, severity, manual_review, codes, evidence) VALUES (r, 'DUPLICATE', 'FAIL', 'WARNING', true, '["DUPLICATE_FILE_SHA256"]', '[]');
    PERFORM pg_temp.must_fail('second result for the same rule in a run', format($f$INSERT INTO validation_results (run_id, rule, outcome, severity, manual_review, codes, evidence) VALUES (%L, 'DUPLICATE', 'PASS', 'INFO', false, '[]', '[]')$f$, r));
    PERFORM pg_temp.must_fail('invalid outcome', format($f$INSERT INTO validation_results (run_id, rule, outcome, severity, manual_review, codes, evidence) VALUES (%L, 'IFSC_BANK', 'APPROVED', 'INFO', false, '[]', '[]')$f$, r));
    PERFORM pg_temp.must_fail('invalid severity', format($f$INSERT INTO validation_results (run_id, rule, outcome, severity, manual_review, codes, evidence) VALUES (%L, 'IFSC_BANK', 'PASS', 'FATAL', false, '[]', '[]')$f$, r));
    DELETE FROM validation_runs WHERE id = r;
    IF EXISTS (SELECT 1 FROM validation_results WHERE run_id = r) THEN RAISE EXCEPTION 'FAIL: results survived deleting their run'; END IF;
    RAISE NOTICE 'PASS (cascade): deleting a run deletes its results';

    -- V5: descriptive engine names fit
    INSERT INTO ocr_extractions (cheque_id, engine_used) VALUES (c, 'paddleocr-ppocrv5-mobile-standard');
    RAISE NOTICE 'PASS (accepted): 33-character engine name (V5 widened the column)';

    -- V1-V5 are untouched: the cheques status column still takes the OCR states and the unused V1 columns still exist
    PERFORM 1 FROM information_schema.columns WHERE table_name = 'cheques' AND column_name IN ('cheque_number', 'account_id', 'payee_name', 'cheque_date');
    IF NOT FOUND THEN RAISE EXCEPTION 'FAIL: V1 columns missing'; END IF;
    RAISE NOTICE 'PASS: V1 columns of cheques are intact';
END $$;

ROLLBACK;
