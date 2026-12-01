# Database Design (PostgreSQL)

## 1. Design Principles

- Every AI/analysis result is stored **with its evidence** (JSONB findings, confidence scores), never as a bare pass/fail.
- OCR confidence and fraud probability are **separate columns**, never merged — per engineering rule.
- Audit log is append-only and polymorphic (references any entity by type+id) so every module can log to the same table.
- All monetary values use `NUMERIC(12,2)`, never float.
- Synthetic data only: `bank_accounts` is seeded with fabricated accounts for development (see `database/seed/`).

## 2. Entity-Relationship Diagram

```mermaid
erDiagram
    USERS ||--o{ CHEQUES : uploads
    USERS ||--o{ MANUAL_REVIEWS : reviews
    USERS ||--o{ AUDIT_LOGS : performs
    BANK_ACCOUNTS ||--o{ CHEQUES : drawn_on
    CHEQUES ||--|| OCR_EXTRACTIONS : has
    CHEQUES ||--|| FRAUD_ANALYSES : has
    CHEQUES ||--|| RISK_SCORES : has
    CHEQUES ||--o{ MANUAL_REVIEWS : subject_of

    USERS {
        uuid id PK
        varchar username
        varchar email
        varchar password_hash
        varchar role
        boolean is_active
        timestamptz created_at
    }

    BANK_ACCOUNTS {
        uuid id PK
        varchar account_number
        varchar routing_number
        varchar account_holder_name
        varchar account_type
        numeric balance
        varchar status
        varchar reference_signature_path
        date opened_date
    }

    CHEQUES {
        uuid id PK
        varchar cheque_number
        uuid account_id FK
        uuid uploaded_by FK
        varchar payee_name
        numeric amount
        date cheque_date
        varchar image_path
        varchar image_hash
        varchar status
        timestamptz uploaded_at
    }

    OCR_EXTRACTIONS {
        uuid id PK
        uuid cheque_id FK
        varchar payee_name_raw
        numeric payee_name_confidence
        numeric amount_numeric_raw
        numeric amount_numeric_confidence
        varchar amount_words_raw
        numeric amount_words_confidence
        date cheque_date_raw
        numeric cheque_date_confidence
        varchar account_number_raw
        numeric account_number_confidence
        varchar routing_number_raw
        numeric routing_number_confidence
        varchar engine_used
        jsonb raw_ocr_payload
        timestamptz processed_at
    }

    FRAUD_ANALYSES {
        uuid id PK
        uuid cheque_id FK
        boolean exact_duplicate_found
        boolean near_duplicate_image_found
        numeric tampering_score
        numeric signature_similarity_score
        numeric anomaly_score
        jsonb findings
        timestamptz analyzed_at
    }

    RISK_SCORES {
        uuid id PK
        uuid cheque_id FK
        numeric ocr_confidence_score
        numeric validation_score
        numeric fraud_score
        numeric composite_risk_score
        varchar decision
        boolean critical_validation_failure
        jsonb decision_reasons
        timestamptz scored_at
    }

    MANUAL_REVIEWS {
        uuid id PK
        uuid cheque_id FK
        uuid reviewer_id FK
        varchar decision
        text comments
        timestamptz reviewed_at
    }

    AUDIT_LOGS {
        uuid id PK
        varchar entity_type
        uuid entity_id
        varchar action
        uuid performed_by FK
        jsonb old_value
        jsonb new_value
        varchar ip_address
        timestamptz created_at
    }
```

## 3. Table Notes

### 3.1 `users`
Roles: `ADMIN`, `REVIEWER`, `OPERATOR`. `password_hash` uses BCrypt (Spring Security default) — never stores plaintext.

### 3.2 `bank_accounts`
Synthetic banking records used by M4 validation. `reference_signature_path` points to a stored sample signature image used by M6 signature comparison. `status`: `ACTIVE`, `CLOSED`, `FROZEN`.

### 3.3 `cheques`
`status` lifecycle: `UPLOADED` → `PROCESSING` → `PROCESSED` → (`APPROVED` | `MANUAL_REVIEW` | `REJECTED`) → optionally `REVIEWED_APPROVED` / `REVIEWED_REJECTED` after M9 manual review. `image_hash` is a perceptual hash (e.g., pHash) used for near-duplicate image detection in M5. A unique index on `(account_id, cheque_number)` supports exact-duplicate detection.

### 3.4 `ocr_extractions`
One row per cheque (1:1). Every extracted field has its own `_confidence` column — this is **OCR confidence**, deliberately separate from `fraud_score` in `risk_scores`, per the engineering rule that the two must never be conflated. `raw_ocr_payload` keeps the full AI service response for traceability/debugging.

### 3.5 `fraud_analyses`
One row per cheque (1:1). `findings` (JSONB) holds the itemized evidence list (e.g., `[{"type":"tampering","detail":"font discontinuity near amount field","confidence":0.72}]`) so every score is explainable. Signature similarity is stored as a raw score here — it is combined into risk, not treated as a standalone verdict.

### 3.6 `risk_scores`
One row per cheque (1:1). `critical_validation_failure` is a boolean gate: when true, `decision` is forced to `REJECTED` or `MANUAL_REVIEW` regardless of `composite_risk_score` — this is the hard separation between business-rule failures and numeric risk required by the engineering rules. `decision_reasons` (JSONB) lists the specific reasons (e.g., `["account_not_found", "amount_exceeds_recent_average_by_400%"]`).

### 3.7 `manual_reviews`
0 or more per cheque — a cheque can be reviewed, escalated, re-reviewed. `decision`: `APPROVED`, `REJECTED`, `ESCALATED`.

### 3.8 `audit_logs`
Polymorphic log: `entity_type` + `entity_id` can reference any table (`CHEQUE`, `MANUAL_REVIEW`, `USER`, `BANK_ACCOUNT`). Append-only — no API exposes update or delete on this table. Indexed on `(entity_type, entity_id)` and `created_at` for M9 reporting queries.

## 4. Indexing Summary

| Table | Index | Purpose |
|---|---|---|
| cheques | `(account_id, cheque_number)` unique | exact duplicate detection |
| cheques | `image_hash` | near-duplicate image lookup |
| cheques | `status` | dashboard queue filtering |
| audit_logs | `(entity_type, entity_id)` | fetch history for a given record |
| audit_logs | `created_at` | time-range reporting |
| bank_accounts | `account_number` unique | validation lookup |

## 5. Migration Strategy

Flyway (bundled with Spring Boot) manages versioned migrations under `database/migrations/` (`V1__init_schema.sql`, `V2__...`). Seed data for synthetic bank accounts lives separately under `database/seed/` and is only applied in dev/test profiles, never in a "production-like" profile.

## M5 additions (migration V6; dev/test seed V7)

- `cheque_field_confirmations` - append-only operator confirmations (original OCR snapshot, confirmed value, status, user, time, version; at most one current row per cheque and field). The only table that stores confirmed personal values.
- `validation_runs` - append-only run history (overall flags, banking source, date-policy status, confirmation versions used, opaque account ref, duplicate-lookup key). `validation_results` - one row per rule per run (outcome, severity, codes, evidence, references; no personal values).
- Index `idx_cheques_file_sha256` for the exact-file duplicate check.
- Dev/test only (`database/seed/V7`): fictional `mock_accounts`, `mock_account_payees`, `mock_cheque_books`, `mock_ifsc_reference`. They never exist in a production database.
- `cheques.status` and V1-V5 are unchanged. Constraint check: `database/checks/m5_postgres_constraints.sql`.

## M6 additions (migration V8)

- `fraud_analysis_runs` (append-only run history; one RUNNING run per cheque enforced by a partial unique index; `review_priority` only on COMPLETED runs), `fraud_module_results` (one row per module per run), `fraud_findings` (tier VERIFIED_FINDING / SUSPICIOUS_INDICATOR / INCONCLUSIVE; a `strength` WEAK/MODERATE/STRONG only on indicators, enforced by a CHECK). All cascade from the cheque.
- Legacy V1 `fraud_analyses`, `risk_scores`, `manual_reviews` are untouched and unused (M8/M9 own the last two).
- Not created by design: fingerprints, signature-reference samples, derived-image artifacts.
- Retention and encryption at rest require MassMutual compliance confirmation; the development environment does not encrypt at rest. Constraint check: `database/checks/m6_postgres_constraints.sql`.

## M7 Stage 1 additions (migration V9)

- V9 only widens the `field` CHECK on `cheque_field_confirmations` to include `AMOUNT`. No table, column or data is added or changed; the confirmed amount is a canonical 2-decimal string in `confirmed_value`, and the OCR snapshot columns are unchanged. There is no currency column.
- M5 staleness and run snapshots read only the four rule-input fields (`ConfirmField.RULE_INPUTS`), so confirming an amount does not change M5 behaviour. Constraint check: `database/checks/m7_amount_constraints.sql`.

## M7 Stage 2 additions (migration V10)

- V10 only widens the `module` CHECK on `fraud_module_results` and `fraud_findings` to include `ANOMALY`. No table or column is added: the anomaly module reuses the M6 evidence register. Existing rows are untouched.
- Stage 2 writes only `ANOMALY` / `NOT_ASSESSED` / `MODULE_DISABLED` module rows and no findings. Constraint check: `database/checks/m7_anomaly_module_constraints.sql`.

## M8 additions (migration V11)

- `decision_runs` - append-only decision history (one row per computation, never updated: every column is non-updatable in the entity). Holds `recommendation` (APPROVE / MANUAL_REVIEW / REJECT, a recommendation for a person), `risk_category`, `deciding_gate`, `decision_mode` (CHECK = `RECOMMENDATION_ONLY`), `policy_version`, `policy_config_hash`, `engine_version`, the ids of the M5 and M6 runs used, `inputs_snapshot` (ids, statuses, timestamps and confirmation STATUSES only), `reasons`, `evidence_status`, `limitations`. A CHECK ties `status = COMPLETED` to a recommendation and category being present. No numeric score, probability or confidence column exists, and no cheque value is stored.
- V1-V10 and the legacy `risk_scores` and `manual_reviews` tables are untouched and unused. Constraint check to run on a throwaway PostgreSQL (see `docs/M8-RISK-DECISION-DESIGN.md`, implementation notes).

