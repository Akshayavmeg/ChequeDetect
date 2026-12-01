-- M7 Stage 2 constraint check. Run against a THROWAWAY PostgreSQL that has V1-V10 applied (never the application database):
--   psql -v ON_ERROR_STOP=1 -f database/checks/m7_anomaly_module_constraints.sql
-- Invented rows inside a transaction that is rolled back. One PASS line per proven constraint.
BEGIN;

CREATE FUNCTION pg_temp.must_fail(label text, stmt text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    BEGIN EXECUTE stmt; EXCEPTION WHEN OTHERS THEN RAISE NOTICE 'PASS (rejected): %', label; RETURN; END;
    RAISE EXCEPTION 'FAIL: accepted but must be rejected: %', label;
END $$;

DO $$
DECLARE u uuid; c uuid; r uuid;
BEGIN
    SELECT id INTO u FROM users WHERE username = 'operator.demo';
    INSERT INTO cheques (id, uploaded_by, image_path, file_sha256, status) VALUES (gen_random_uuid(), u, 'check/anom.png', repeat('e', 64), 'OCR_COMPLETED') RETURNING id INTO c;
    INSERT INTO fraud_analysis_runs (cheque_id, run_number, status, rules_version, review_priority) VALUES (c, 1, 'COMPLETED', 'm6.1', 'NONE_RAISED') RETURNING id INTO r;

    INSERT INTO fraud_module_results (run_id, module, status, reason_code) VALUES (r, 'ANOMALY', 'NOT_ASSESSED', 'MODULE_DISABLED');
    RAISE NOTICE 'PASS (accepted): an ANOMALY module result';
    PERFORM pg_temp.must_fail('a second ANOMALY result in the same run', format($f$INSERT INTO fraud_module_results (run_id, module, status) VALUES (%L, 'ANOMALY', 'NOT_ASSESSED')$f$, r));
    INSERT INTO fraud_findings (run_id, module, tier, code, evidence) VALUES (r, 'ANOMALY', 'INCONCLUSIVE', 'INSUFFICIENT_HISTORY', '[]'::jsonb);
    RAISE NOTICE 'PASS (accepted): an ANOMALY inconclusive finding';
    INSERT INTO fraud_findings (run_id, module, tier, code, strength, evidence) VALUES (r, 'ANOMALY', 'SUSPICIOUS_INDICATOR', 'X', 'WEAK', '[]'::jsonb);
    RAISE NOTICE 'PASS (accepted): an ANOMALY indicator carrying a strength';

    PERFORM pg_temp.must_fail('an ANOMALY fact or inconclusive finding with a strength (ordinal strength is for indicators only)', format($f$INSERT INTO fraud_findings (run_id, module, tier, code, strength, evidence) VALUES (%L, 'ANOMALY', 'INCONCLUSIVE', 'X', 'WEAK', '[]'::jsonb)$f$, r));
    PERFORM pg_temp.must_fail('an indicator without a strength', format($f$INSERT INTO fraud_findings (run_id, module, tier, code, evidence) VALUES (%L, 'ANOMALY', 'SUSPICIOUS_INDICATOR', 'X', '[]'::jsonb)$f$, r));
    PERFORM pg_temp.must_fail('an unknown module name in results', format($f$INSERT INTO fraud_module_results (run_id, module, status) VALUES (%L, 'RISK', 'NOT_ASSESSED')$f$, r));
    PERFORM pg_temp.must_fail('a lower-case module name in findings', format($f$INSERT INTO fraud_findings (run_id, module, tier, code, evidence) VALUES (%L, 'anomaly', 'INCONCLUSIVE', 'X', '[]'::jsonb)$f$, r));
    PERFORM pg_temp.must_fail('an invalid module status', format($f$INSERT INTO fraud_module_results (run_id, module, status) VALUES (%L, 'PATTERNS', 'DISABLED')$f$, r));

    INSERT INTO fraud_module_results (run_id, module, status) VALUES (r, 'TAMPERING', 'NOT_ASSESSED'), (r, 'DUPLICATE', 'NOT_ASSESSED'), (r, 'SIGNATURE', 'NOT_ASSESSED'), (r, 'PATTERNS', 'NOT_ASSESSED');
    RAISE NOTICE 'PASS (accepted): the four M6 modules still work beside ANOMALY';

    DELETE FROM cheques WHERE id = c; -- cascade: nothing is left behind
    DELETE FROM users WHERE false;
END $$;

ROLLBACK;
