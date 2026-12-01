# M7 - Amount and transaction anomalies

**Status: implemented and verified. The module ships DISABLED in every configuration (`app.fraud.modules.ANOMALY=false`) and has NOT been evaluated.**
**Every detector threshold below is an unvalidated assumption until it is evaluated on an approved, representative, labelled dataset. No accuracy figure (including any 90% target) is claimed or implied.** A result means "unusual compared with this account's own earlier operator-confirmed records". It never means anything about intent, and it never approves, rejects or scores a cheque.

## 1. Architecture
- **Database:** V9 widens the confirmation field list with `AMOUNT`; V10 widens the module list of `fraud_module_results` and `fraud_findings` with `ANOMALY`. Both only replace a CHECK constraint, no table or data changes. Results reuse the M6 evidence register.
- **Backend:** package `anomaly/`. `AnomalyData` is a read-only port (eight read methods, no write, no OCR access) with `AnomalyReadRepository` (a bare `Repository`, narrow projections) and `JpaAnomalyData`. `AnomalyDetectors` are pure functions over plain inputs, `Stats` holds the arithmetic, and `AnomalyModule` wires them to the data and plugs into the M6 `FraudEngine` as the fifth independent module. The M6 `FraudData` port is unchanged.
- **Reused from M6:** evidence tiers, `FraudEvidenceGuard` (allow-listed codes, stated comparison, wording check, strength cap), `PriorityCalculator`, asynchronous run and history, audit events, role rules.
- **Frontend:** `AnomalyAnalysis` inside the existing fraud evidence panel (ADMIN and REVIEWER); the operator only ever sees the neutral referral status.
- **AI service:** not involved (the statistics are plain arithmetic in the backend).

## 2. Inputs and eligibility
Only operator-confirmed amount, cheque date and payee of the cheque under analysis, plus the account resolved by its latest completed M5 run. Amounts are confirmed through the M5 confirmation workflow (`AMOUNT`, rupees assumed, 2 decimals, maximum 999,999,999.99).
A historical record is eligible only if it is another cheque of the SAME resolved account whose current confirmation of that field holds a value (confirmed as read or corrected), confirmed BEFORE the analysed cheque's own confirmation, and:
- **exact duplicates:** a cheque whose file is byte-identical to an earlier upload is excluded (each distinct file counts once); a cheque identical to the analysed one is excluded too;
- **M5 critical failures:** a cheque whose latest completed M5 run had a critical failure is excluded;
- unreadable or unconfirmed values, other accounts and unresolved accounts are excluded; there is never a fallback to another account.
The duplicate and critical-failure rules are conservative assumptions that need MassMutual confirmation. Policy name stored with every result: `anomaly.eligibility.1`.

## 3. Detectors and statistical methods (thresholds are `app.anomaly.*`)
| ID | Code | Method | Shipped thresholds |
|---|---|---|---|
| A1 | `AMOUNT_HIGH_FOR_ACCOUNT` / `AMOUNT_LOW_FOR_ACCOUNT` | robust deviation `(amount - median) / max(1.4826 x MAD, 5% x median)` | min history 10; WEAK >= 3.5; MODERATE >= 6.0 |
| A2 | `AMOUNT_STEP_CHANGE` | amount / median of the 5 most recently confirmed amounts (or inverse) | 5 records; WEAK >= 3x; MODERATE >= 5x |
| A4 | `CHEQUE_FREQUENCY_BURST` | cheques (this one included) in the trailing window `[date-6, date]` of confirmed dates vs the account's own earlier window counts (median, MAD with a floor of 1) | min history 10; at least 4 in the window; WEAK >= 3; MODERATE >= 5 |
| A5 | `NEW_PAYEE_FOR_ACCOUNT` | normalised confirmed payee not among the account's earlier confirmed payees nor its reference payee list | min history 10 unless on the reference list; always WEAK |
Insufficient history, or an unconfirmed amount, date or payee, gives an INCONCLUSIVE finding (`INSUFFICIENT_*`, `*_NOT_CONFIRMED`, `ACCOUNT_NOT_RESOLVED`). A normal result adds no finding, only a measurement (`WITHIN_NORMAL_RANGE`).

## 4. Evidence model
Anomaly findings are SUSPICIOUS_INDICATOR (ordinal WEAK or MODERATE, never STRONG: capped in config, in the detectors and in the guard) or INCONCLUSIVE. The module produces no VERIFIED_FINDING. Every indicator states `comparedWith`, carries the measured values (amount, median, scale, deviation, counts, lowest and highest earlier value) and pointers (ids only) to the earlier records it was compared with (`BASELINE_RECORD`, `RECENT_RECORD`, `SAME_WINDOW`; none for A5, to avoid exposing payee text). Module measurements hold one record per detector, the baseline policy and the oldest and newest confirmation time of each baseline. Findings stay in their own module, separate from OCR, M5 and the other M6 modules. The priority band is the M6 calculator: one module alone reaches at most ELEVATED, WEAK indicators never raise the band, HIGH needs two independent modules. There is no probability, percentage, confidence or score anywhere; the robust deviation is a descriptive statistic.

## 5. API behaviour
No new endpoint. `POST/GET /api/v1/cheques/{id}/fraud-analysis` now lists five modules; `ANOMALY` is `NOT_ASSESSED / MODULE_DISABLED` while the flag is off (or `MODULE_NOT_IMPLEMENTED` if it were enabled without a runner). ADMIN and REVIEWER only for details (403 for OPERATOR, 401 anonymous); the operator gets the neutral referral status. Runs are append-only and audited (`FRAUD_ANALYSIS_STARTED/COMPLETED`, `FRAUD_EVIDENCE_VIEWED`); audit rows hold statuses and the band, never an amount, payee or account number.

## 6. Frontend behaviour
The "Amount and transaction anomalies" section shows, for A1, A2, A4 and A5: within the account's normal range, unusual (weak or moderate indicator), inconclusive (with the reason and the counts), or not assessed. It shows the comparison context (typical amount, range, window counts, payee history), when the earlier records were confirmed, the evidence level, and a statement that unusual is not wrong. When the module is off it says so plainly and never reads as a clear result. Region and image features of M6 are unchanged.

## 7. Security and privacy controls
Local and offline: no external service or model. No cheque image is created, altered or used for M7; tests use invented database records and generic numbers on mock accounts. IDRBT data is not used. The read port exposes no OCR text and no write path (verified by source-scan tests). Evidence shows ids, counts and amounts of the cheque under analysis, never account numbers or payee names. Audit rows are append-only. Encryption at rest and retention remain open compliance items (see M6 notes).

## 8. Test evidence (final run)
Backend 455/455 (M1-M4 52, M5 251, M6 58, M7 amount 41, M7 foundation and port 17, M7 detectors and module 36); frontend 79/79 with `tsc` clean; AI service 53/53. Full-stack on a throwaway React -> nginx -> Spring Boot -> PostgreSQL -> AI-service chain with ANOMALY enabled there only: 25/25 checks. Details in the final M7 report.

## 9. Known limitations
Nothing is evaluated against labelled data and the system's own confirmed history is tiny, so most real results will be INCONCLUSIVE at first. The 5% scale floor means differences below about 17% of an account's typical amount are never flagged. "Recent" means most recently confirmed, not latest cheque date, and history only includes records confirmed before the analysed cheque. Payee spelling variants count as a new payee (WEAK only). A4 overlaps in spirit with the M6 pattern module but compares an account with its own history. Rupees are assumed; there is no currency field.

## 10. Deferred business decisions (need MassMutual)
Confirm the duplicate and critical-failure exclusions; minimum history sizes and window lengths; whether an unseen payee matters; whether OPERATORs should see anomaly detail (default: no); retention of baseline data; whether cheques that failed validation may ever count as history; the evaluation dataset and protocol required before the flag may be enabled (approved labelled data, measured false-alert counts, reviewer protocol, compliance sign-off); encryption at rest and retention periods.
