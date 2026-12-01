-- M6 constraint check. Run against a THROWAWAY PostgreSQL that has V1-V8 applied (never the application database):
--   psql -v ON_ERROR_STOP=1 -f database/checks/m6_postgres_constraints.sql
-- Invented rows inside a transaction that is rolled back. One PASS line per proven constraint.
BEGIN;

CREATE FUNCTION pg_temp.must_fail(label text, stmt text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    BEGIN EXECUTE stmt; EXCEPTION WHEN OTHERS THEN RAISE NOTICE 'PASS (rejected): %', label; RETURN; END;
    RAISE EXCEPTION 'FAIL: accepted but must be rejected: %', label;
END $$;

DO $$
DECLARE u uuid; c uuid; r uuid; r2 uuid; v uuid;
BEGIN
    SELECT id INTO u FROM users WHERE username = 'operator.demo';
    INSERT INTO cheques (id, uploaded_by, image_path, file_sha256, status) VALUES (gen_random_uuid(), u, 'check/x.png', repeat('b', 64), 'OCR_COMPLETED') RETURNING id INTO c;
    INSERT INTO validation_runs (cheque_id, run_number, status, rules_version) VALUES (c, 1, 'COMPLETED', 'm5.final') RETURNING id INTO v;

    -- runs
    INSERT INTO fraud_analysis_runs (cheque_id, run_number, status, rules_version, m5_run_id) VALUES (c, 1, 'RUNNING', 'm6.1', v) RETURNING id INTO r;
    PERFORM pg_temp.must_fail('second RUNNING analysis for the same cheque', format($f$INSERT INTO fraud_analysis_runs (cheque_id, run_number, status, rules_version) VALUES (%L, 2, 'RUNNING', 'm6.1')$f$, c));
    PERFORM pg_temp.must_fail('duplicate run number', format($f$INSERT INTO fraud_analysis_runs (cheque_id, run_number, status, rules_version, review_priority) VALUES (%L, 1, 'COMPLETED', 'm6.1', 'NONE_RAISED')$f$, c));
    PERFORM pg_temp.must_fail('invalid status', format($f$INSERT INTO fraud_analysis_runs (cheque_id, run_number, status, rules_version) VALUES (%L, 3, 'DONE', 'm6.1')$f$, c));
    PERFORM pg_temp.must_fail('COMPLETED without a review priority', format($f$INSERT INTO fraud_analysis_runs (cheque_id, run_number, status, rules_version) VALUES (%L, 3, 'COMPLETED', 'm6.1')$f$, c));
    PERFORM pg_temp.must_fail('review priority on a non-completed run', format($f$INSERT INTO fraud_analysis_runs (cheque_id, run_number, status, rules_version, review_priority) VALUES (%L, 3, 'FAILED', 'm6.1', 'HIGH')$f$, c));
    PERFORM pg_temp.must_fail('priority outside NONE_RAISED/ELEVATED/HIGH (no decision or score vocabulary)', format($f$INSERT INTO fraud_analysis_runs (cheque_id, run_number, status, rules_version, review_priority) VALUES (%L, 3, 'COMPLETED', 'm6.1', 'REJECTED')$f$, c));
    PERFORM pg_temp.must_fail('run for an unknown cheque', $f$INSERT INTO fraud_analysis_runs (cheque_id, run_number, status, rules_version) VALUES (gen_random_uuid(), 1, 'RUNNING', 'm6.1')$f$);
    UPDATE fraud_analysis_runs SET status = 'COMPLETED', review_priority = 'NONE_RAISED', completed_at = now() WHERE id = r;
    INSERT INTO fraud_analysis_runs (cheque_id, run_number, status, rules_version) VALUES (c, 2, 'RUNNING', 'm6.1') RETURNING id INTO r2;
    RAISE NOTICE 'PASS (accepted): a new run once the previous one finished';
    UPDATE fraud_analysis_runs SET status = 'FAILED', error_code = 'X' WHERE id = r2;

    -- module results
    INSERT INTO fraud_module_results (run_id, module, status) VALUES (r, 'PATTERNS', 'COMPLETED');
    PERFORM pg_temp.must_fail('same module twice in a run', format($f$INSERT INTO fraud_module_results (run_id, module, status) VALUES (%L, 'PATTERNS', 'COMPLETED')$f$, r));
    PERFORM pg_temp.must_fail('unknown module', format($f$INSERT INTO fraud_module_results (run_id, module, status) VALUES (%L, 'NEAR_DUPLICATE', 'COMPLETED')$f$, r));
    PERFORM pg_temp.must_fail('unknown module status', format($f$INSERT INTO fraud_module_results (run_id, module, status) VALUES (%L, 'TAMPERING', 'CLEAR')$f$, r));

    -- findings: tiers and the strength rule
    INSERT INTO fraud_findings (run_id, module, tier, code, strength, evidence) VALUES (r, 'PATTERNS', 'SUSPICIOUS_INDICATOR', 'ACCOUNT_BURST', 'WEAK', '[]');
    INSERT INTO fraud_findings (run_id, module, tier, code, strength, evidence) VALUES (r, 'DUPLICATE', 'VERIFIED_FINDING', 'M5_DUPLICATE_FILE_SHA256', NULL, '[]');
    INSERT INTO fraud_findings (run_id, module, tier, code, strength, evidence) VALUES (r, 'SIGNATURE', 'INCONCLUSIVE', 'SIGNATURE_COMPARISON_NOT_PERFORMED', NULL, '[]');
    RAISE NOTICE 'PASS (accepted): indicator with strength, fact and inconclusive without';
    PERFORM pg_temp.must_fail('indicator without a strength', format($f$INSERT INTO fraud_findings (run_id, module, tier, code, evidence) VALUES (%L, 'PATTERNS', 'SUSPICIOUS_INDICATOR', 'X', '[]')$f$, r));
    PERFORM pg_temp.must_fail('verified finding with a strength', format($f$INSERT INTO fraud_findings (run_id, module, tier, code, strength, evidence) VALUES (%L, 'DUPLICATE', 'VERIFIED_FINDING', 'X', 'STRONG', '[]')$f$, r));
    PERFORM pg_temp.must_fail('inconclusive finding with a strength', format($f$INSERT INTO fraud_findings (run_id, module, tier, code, strength, evidence) VALUES (%L, 'SIGNATURE', 'INCONCLUSIVE', 'X', 'WEAK', '[]')$f$, r));
    PERFORM pg_temp.must_fail('tier outside the three approved tiers', format($f$INSERT INTO fraud_findings (run_id, module, tier, code, evidence) VALUES (%L, 'PATTERNS', 'CONFIRMED_FRAUD', 'X', '[]')$f$, r));
    PERFORM pg_temp.must_fail('strength outside WEAK/MODERATE/STRONG (no numeric scores)', format($f$INSERT INTO fraud_findings (run_id, module, tier, code, strength, evidence) VALUES (%L, 'PATTERNS', 'SUSPICIOUS_INDICATOR', 'X', '0.97', '[]')$f$, r));
    PERFORM pg_temp.must_fail('finding for an unknown run', $f$INSERT INTO fraud_findings (run_id, module, tier, code, evidence) VALUES (gen_random_uuid(), 'PATTERNS', 'INCONCLUSIVE', 'X', '[]')$f$);

    -- deletion follows the source cheque (derived data is not retained beyond it); the M5 run link is only a reference
    DELETE FROM validation_runs WHERE id = v;
    IF NOT EXISTS (SELECT 1 FROM fraud_analysis_runs WHERE id = r AND m5_run_id IS NULL) THEN RAISE EXCEPTION 'FAIL: m5_run_id should become NULL when the M5 run goes'; END IF;
    RAISE NOTICE 'PASS: deleting an M5 run only clears the reference';
    DELETE FROM cheques WHERE id = c;
    IF EXISTS (SELECT 1 FROM fraud_analysis_runs WHERE cheque_id = c) OR EXISTS (SELECT 1 FROM fraud_findings WHERE run_id IN (r, r2)) OR EXISTS (SELECT 1 FROM fraud_module_results WHERE run_id IN (r, r2)) THEN
        RAISE EXCEPTION 'FAIL: fraud rows survived deleting their cheque';
    END IF;
    RAISE NOTICE 'PASS (cascade): deleting the cheque deletes its runs, module results and findings';

    -- nothing outside the approved design exists
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = 'public' AND table_name IN ('image_fingerprints', 'signature_reference_samples', 'fraud_artifacts')) THEN
        RAISE EXCEPTION 'FAIL: a table that M6 must not create exists';
    END IF;
    RAISE NOTICE 'PASS: no fingerprint, signature-reference or artifact tables';
    -- legacy tables untouched and empty
    IF (SELECT count(*) FROM fraud_analyses) + (SELECT count(*) FROM risk_scores) + (SELECT count(*) FROM manual_reviews) <> 0 THEN RAISE EXCEPTION 'FAIL: legacy tables have rows'; END IF;
    RAISE NOTICE 'PASS: legacy fraud_analyses / risk_scores / manual_reviews are unused';
END $$;

ROLLBACK;
