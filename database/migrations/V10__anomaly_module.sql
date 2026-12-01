-- M7 Stage 2: register the ANOMALY module in the existing M6 evidence register (no new evidence tables).
-- Only widens the allowed module list of fraud_module_results and fraud_findings. No data is read, changed or deleted; V1-V9 are untouched.
-- The module ships DISABLED (app.fraud.modules.ANOMALY=false) and Stage 2 produces no anomaly findings.
ALTER TABLE fraud_module_results DROP CONSTRAINT fraud_module_results_module_check;
ALTER TABLE fraud_module_results ADD CONSTRAINT fraud_module_results_module_check
    CHECK (module IN ('TAMPERING', 'DUPLICATE', 'SIGNATURE', 'PATTERNS', 'ANOMALY'));
ALTER TABLE fraud_findings DROP CONSTRAINT fraud_findings_module_check;
ALTER TABLE fraud_findings ADD CONSTRAINT fraud_findings_module_check
    CHECK (module IN ('TAMPERING', 'DUPLICATE', 'SIGNATURE', 'PATTERNS', 'ANOMALY'));
