SET session_replication_role = replica;   -- FKs off: only the CHECK and UNIQUE constraints of decision_runs are under test
\set VERBOSITY terse
\echo T1 valid COMPLETED row (expect INSERT 0 1)
INSERT INTO decision_runs (cheque_id, run_number, status, recommendation, risk_category, deciding_gate, decision_mode, policy_version, policy_config_hash, engine_version, started_at)
VALUES ('00000000-0000-0000-0000-000000000001', 1, 'COMPLETED', 'MANUAL_REVIEW', 'NOT_ASSESSABLE', 'G0', 'RECOMMENDATION_ONLY', 'p', repeat('a',64), 'e', now());
\echo T2 COMPLETED without a recommendation (expect violation)
INSERT INTO decision_runs (cheque_id, run_number, status, decision_mode, policy_version, policy_config_hash, engine_version, started_at)
VALUES ('00000000-0000-0000-0000-000000000001', 2, 'COMPLETED', 'RECOMMENDATION_ONLY', 'p', repeat('a',64), 'e', now());
\echo T3 FAILED carrying a recommendation (expect violation)
INSERT INTO decision_runs (cheque_id, run_number, status, recommendation, risk_category, decision_mode, policy_version, policy_config_hash, engine_version, started_at)
VALUES ('00000000-0000-0000-0000-000000000001', 3, 'FAILED', 'APPROVE', 'NO_CONCERN_IDENTIFIED', 'RECOMMENDATION_ONLY', 'p', repeat('a',64), 'e', now());
\echo T4 decision_mode other than RECOMMENDATION_ONLY (expect violation)
INSERT INTO decision_runs (cheque_id, run_number, status, recommendation, risk_category, decision_mode, policy_version, policy_config_hash, engine_version, started_at)
VALUES ('00000000-0000-0000-0000-000000000001', 4, 'COMPLETED', 'MANUAL_REVIEW', 'BLOCKED', 'AUTOMATIC', 'p', repeat('a',64), 'e', now());
\echo T5 unknown recommendation value (expect violation)
INSERT INTO decision_runs (cheque_id, run_number, status, recommendation, risk_category, decision_mode, policy_version, policy_config_hash, engine_version, started_at)
VALUES ('00000000-0000-0000-0000-000000000001', 5, 'COMPLETED', 'MAYBE', 'BLOCKED', 'RECOMMENDATION_ONLY', 'p', repeat('a',64), 'e', now());
\echo T6 duplicate run number for the same cheque (expect violation)
INSERT INTO decision_runs (cheque_id, run_number, status, recommendation, risk_category, decision_mode, policy_version, policy_config_hash, engine_version, started_at)
VALUES ('00000000-0000-0000-0000-000000000001', 1, 'COMPLETED', 'MANUAL_REVIEW', 'BLOCKED', 'RECOMMENDATION_ONLY', 'p', repeat('a',64), 'e', now());
\echo T7 valid FAILED row (expect INSERT 0 1)
INSERT INTO decision_runs (cheque_id, run_number, status, decision_mode, policy_version, policy_config_hash, engine_version, started_at, error_code)
VALUES ('00000000-0000-0000-0000-000000000001', 7, 'FAILED', 'RECOMMENDATION_ONLY', 'p', repeat('a',64), 'e', now(), 'DECISION_ENGINE_ERROR');
\echo T8 columns that must not exist
SELECT count(*) AS numeric_or_score_like_columns FROM information_schema.columns WHERE table_name='decision_runs' AND (column_name ~ 'score|probab|confidence|weight' OR data_type IN ('numeric','double precision','real'));
SELECT count(*) AS rows_stored FROM decision_runs;
SELECT count(*) AS legacy_tables_still_empty FROM (SELECT 1 FROM risk_scores UNION ALL SELECT 1 FROM manual_reviews) x;
