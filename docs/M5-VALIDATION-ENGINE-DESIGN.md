# M5 - Validation Engine: Final Design for Approval

Status: **IMPLEMENTED (2026-11-28)** as approved. This is the single authoritative version. Section 15 lists the small clarifications made while implementing; nothing in them changes an approved rule.

Scope guard: validation only. No fraud detection (M6), no automatic approval or rejection, no change to OCR rules, the FastAPI service, existing migrations, `OcrService` or `cheques.status`, no synthetic cheque images, no deletion of data or files.

Numbering note: `docs/development-roadmap.md` calls banking validation "M4" and duplicate detection "M5". The delivered M4 was OCR integration, so this M5 combines both; the roadmap is renumbered at implementation.

Business policies MassMutual has not confirmed are marked **[Q-n]** and listed separately in section 14. Anything marked "development assumption" is configuration, not a decision, and is labelled as such in API responses and the UI.

---

## 1. Approved design decisions (all eight retained)

| # | Decision | Where applied |
|---|---|---|
| 1 | Operator-entered/confirmed account reference is the only way to resolve an account; the OCR account number is a suggestion only; not uniquely identified -> INCONCLUSIVE + manual review. | 3.3, 5.2 |
| 2 | Expected payee: operator-entered and/or the mock account's permitted payees; neither -> NOT_APPLICABLE; nothing invented; no FAIL from unverified OCR payee text. | 5.4 |
| 3 | Cheque validity policy is configurable; issue date, future-dated and expired are distinct; three months is a labelled development assumption. | 5.3, 8 |
| 4 | Explicit confirm/correct mechanism for account number, payee name and cheque date, preserving OCR value, confirmed value, status and audit. | 4, 7, 9 |
| 5 | Five outcomes (PASS, FAIL, INCONCLUSIVE, NOT_APPLICABLE, ERROR); missing or unverified OCR never independently FAILs; OCR confidence stays separate; evidence source recorded on every result; no fraud scores or decisions. | 3.2, 3.4, 5 |
| 6 | Duplicates: exact file SHA-256 and in-system cheque-reference matching, each result referencing the matching record; everything else deferred. | 5.5 |
| 7 | Mock banking data separate from production integrations, fictional only, provider interface ready for a future approved integration. | 6 |
| 8 | Preserve M1-M4, additive migrations only, Spring Boot is the validation authority, no M6. | 12, 13 |

---

## 2. Existing architecture assessment

| Area | Current state (verified in code) | Consequence for M5 |
|---|---|---|
| Backend | Spring Boot 4.2, Java 17, JPA (`ddl-auto: validate`), Flyway, stateless JWT. Layers: controller / service / repository / entity / dto / exception / ocr / storage. | New `validation` package in the same layering. |
| `cheques` | `id, uploaded_by, image_path, original_filename, content_type, file_size_bytes, file_sha256, status, ocr_started_at, uploaded_at`, plus unused V1 columns (`cheque_number, account_id, payee_name, amount, cheque_date, image_hash`) and unique `(account_id, cheque_number)`. Status: `UPLOADED / OCR_PROCESSING / OCR_COMPLETED / OCR_FAILED`. | `status` drives the OCR claim and the OCR GET. **M5 never writes it.** Unused V1 columns stay unused. |
| `ocr_extractions` | One row per cheque; `raw_ocr_payload` JSONB = validated AI response. A completed cheque cannot be re-OCR'd (409), so the stored extraction is stable. | M5 reads it through a typed `OcrView`; never modifies it. |
| OCR response | Per field `value` (null unless `DETECTED`), `confidence`, `status`, `verification`. Tested rules: cheque number, strict IFSC. Bank name = proxy. Payee, amount, words, date, account number = unverified heuristics. | Trust differs per input; the evidence model (3.2) carries this into every result. |
| `bank_accounts` (V1) | US-style `routing_number`, no IFSC, 3 dev rows, FK target of `cheques.account_id`. | Untouched and unused by M5 [Q-7]. |
| Empty tables | `fraud_analyses`, `risk_scores` (has `critical_validation_failure`), `manual_reviews`. | M5 writes none of them; its flags are future M8 inputs. |
| Audit | `audit_logs`, append-only by convention; metadata only, never values. | M5 adds confirmation and validation events under the same rule. |
| Security | JWT; `@PreAuthorize`. Upload/OCR start: ADMIN, OPERATOR. GETs: any authenticated role. REVIEWER read-only. One JSON error envelope. | Same model (section 9). |
| Migrations | `database/migrations`: V1, V3, V4, V5. `database/seed`: V2 (dev/test only). | New schema = V6 (migrations); mock tables/data = V7 (seed, never in production). |
| FastAPI | Stateless OCR only. | Unchanged; never called by validation. |
| Frontend | No cheque detail page; the Extraction modal (`OcrResultPanel`) shows OCR output. | Confirmation and Validation sections are added to the same modal. |
| Tests | Backend tests use H2 (schema from entities, Flyway off). | H2 hid the M4 `VARCHAR(30)` bug, so M5 adds a Postgres migration check (section 11). |

Constraints: (1) only the cheque number and IFSC come from tested rules; account number, date and payee are unevaluated heuristics; (2) a missing field says nothing about the cheque; (3) OCR confidence, validation, fraud and decisions are separate concepts.

---

## 3. Architecture and common principles

```
React (modal) --JWT--> Spring Boot
   Confirmation section --> ConfirmationService      (cheque_field_confirmations)
   Validation section   --> ValidationService
                              |-- ValidationContextBuilder (cheque, typed OcrView, current confirmations, clock, config)
                              |-- BankingDataProvider (interface)
                              |      |-- MockBankingDataProvider   [profiles dev|test only]
                              |      '-- future approved provider  [not designed or built]
                              |-- EvidenceGuard (enforces 3.4 after every rule)
                              '-- 6 independent ValidationRule implementations (pure)
                           PostgreSQL: cheque_field_confirmations, validation_runs, validation_results
FastAPI: OCR only
```
Rules are independent: `evaluate(ValidationContext) -> RuleResult`. A rule never reads another rule's result; the shared resolved account comes from the context builder (3.3). A rule that throws yields `ERROR` for that rule only; the others complete. No decision, approval, rejection, fraud or risk field exists anywhere in the schema, API or UI.

### 3.1 Result model (identical for all six rules)
```
RuleResult {
  rule:         CHEQUE_SERIES | ACCOUNT_STATUS | CHEQUE_DATE | PAYEE_MATCH | DUPLICATE | IFSC_BANK
  outcome:      PASS | FAIL | INCONCLUSIVE | NOT_APPLICABLE | ERROR
  severity:     INFO | WARNING | CRITICAL          (weight of a FAIL; INFO otherwise)
  codes:        [string]
  manualReview: boolean
  evidence:     [ { input, source, ocrConfidence?, reliabilityFlagged? } ]    every consequential input, every result
  policy:       { id, status } | null               only for policy-driven rules
  references:   [ { type, id, matchedOn } ]         duplicate matches only
  detail:       small JSON of non-sensitive numbers/booleans (scores, counts, indicative flags)
}
```
Outcomes:
- `PASS`: every consequential input was qualified and the rule holds.
- `FAIL`: qualified inputs violate the rule when compared against a non-OCR reference (3.4 P3).
- `INCONCLUSIVE`: an input is missing, unconfirmed, unresolved, ambiguous or unqualified. The only outcome a missing or unverified OCR input can cause.
- `NOT_APPLICABLE`: nothing to check (documented per rule).
- `ERROR`: technical failure of that rule; shown as "could not be evaluated", never as a business failure.

### 3.2 Evidence sources
| Source | Meaning | Qualified to support PASS/FAIL? |
|---|---|---|
| `OPERATOR_CONFIRMED` | Operator confirmed the OCR reading as read, or corrected it (section 4). | Yes |
| `OPERATOR_PROVIDED` | Operator-entered value with no OCR counterpart (expected payee). | Yes |
| `AUTHORITATIVE_DATA` | Banking provider data (mock in development; `banking_source` says which). | Yes |
| `INTERNAL_RECORD` | Other cheque and validation records in this system. | Yes |
| `SYSTEM_CLOCK_CONFIG` | Business date and policy configuration. | Yes |
| `OCR_EVALUATED_RULE` | Cheque number or strict-format IFSC (measured rules, not human-checked). | Yes, unless reliability-flagged |
| `OCR_PROXY` | Bank name from keyword + IFSC prefix. | No |
| `OCR_UNVERIFIED` | Heuristic with no ground truth (account number, payee, date). | No |
Reliability flag (marks an `OCR_EVALUATED_RULE` input as unqualified): confidence < `min-field-confidence`, bank is Canara (measured 4/10 for the cheque number), or the cheque number was taken from a longer digit run. A flagged input is treated exactly like `OCR_UNVERIFIED`.

### 3.3 Account identification (decision 1)
- Only an **operator-confirmed** `ACCOUNT_NUMBER` (section 4) can resolve an account: either typed/corrected by the operator, or an OCR suggestion the operator explicitly confirmed.
- The OCR account number is a **suggestion only**. The confirmation endpoint may return a masked suggestion (last four digits) when the OCR value exactly matches exactly one provider account. It has no effect on any rule until the operator confirms it. No fuzzy matching, ever.
- Resolution: a confirmed number resolves iff exactly one exact provider match exists. Otherwise `UNRESOLVED` with a reason (`ACCOUNT_NOT_CONFIRMED`, `ACCOUNT_MARKED_UNREADABLE`, `ACCOUNT_NOT_FOUND`, `ACCOUNT_AMBIGUOUS`). Every unresolved state makes the account-dependent rules `INCONCLUSIVE` with `manualReview = true`. (Exception: a *confirmed* number absent from authoritative data is a FAIL under `ACCOUNT_STATUS` only, see 5.2.)
- Only the opaque `account_ref` is stored on the run, never the account number.

### 3.4 Uniform principles (apply identically to all six rules; enforced by `EvidenceGuard`)
- **P1 Evidence:** every result lists each consequential input with its source (3.2).
- **P1a Scope (per rule):** every principle below is evaluated **separately for each rule**, using only *that rule's own declared required inputs* and *that rule's own comparison reference* (table 3.5). An unreliable, missing or unconfirmed input affects only the rules that declare it as required; it never changes, blocks or downgrades any other rule's result.
- **P2 Reliable inputs:** a rule returns `INCONCLUSIVE`, never PASS or FAIL, only when **one of its own required inputs** is `OCR_UNVERIFIED`, `OCR_PROXY`, reliability-flagged, missing or unconfirmed. It may attach an *indicative* result in `detail` (for example `indicativeSimilarity`, `inRange`) so a reviewer knows where to look.
- **P3 FAIL requires both:** a rule may return `FAIL` only when (i) **all of its own required inputs are reliable** (qualified, 3.2) **and** (ii) the **comparison reference is sufficiently trusted** for that rule (table 3.5: authoritative provider data, another cheque record that is itself reliable, an operator-provided value, or configuration/clock). If either condition fails, the rule is `INCONCLUSIVE`. An OCR value alone can never FAIL.
- **P4 Severity:** FAIL severity is `WARNING`. `CRITICAL` additionally requires: the rule's business policy marked confirmed (`policy-confirmed.<RULE>`, all `false` initially [Q-4]) and, for rules using banking data, `banking_source` other than `MOCK`. `PAYEE_MATCH` and `IFSC_BANK` can never be CRITICAL. **With the initial configuration `criticalFailure` is `false` for every rule. This is only a severity cap: it does not weaken or suppress outcomes.** A reliably established duplicate (or date, series, account or IFSC) violation is still an ordinary `FAIL` with `severity = WARNING` and `manualReview = true`.
- **P5 Manual review (per rule):** `manualReview = true` for that rule's FAIL, INCONCLUSIVE and ERROR, for a result carrying a reliability-flagged input, and for date results while the date policy is unconfirmed. PASS and NOT_APPLICABLE are otherwise `false`. A rule's manual-review requirement is recorded on that rule only; the run-level flag merely aggregates for display.
- **P6 Confidence separate:** OCR confidence appears only as evidence detail (and drives the reliability flag); it never changes an outcome by itself.
- **P7 Guard (per rule):** `EvidenceGuard` runs on each `RuleResult` in isolation, reads only that rule's declared inputs and evidence, and can only rewrite that rule's own result (adding `GUARD_DOWNGRADED`). It holds no cross-rule state. A test fails if a rule ever needs rewriting on a normal path.

Run-level fields are **descriptive aggregates computed after all six rules finish; they never feed back into a rule**: `criticalFailure = any FAIL with CRITICAL` (always false initially); `manualReviewRequired = any manualReview`; `overall = HAS_CRITICAL_FAILURE` (any CRITICAL FAIL; never in the initial configuration) `| NEEDS_REVIEW` (any rule has `manualReview`) `| PASSED_WITH_WARNINGS` (no manual review, but at least one informational code such as `BANK_NAME_NOT_CORROBORATED`) `| ALL_PASSED` (every rule PASS or NOT_APPLICABLE, no codes). Every rule's individual result is preserved exactly as the rule produced it.

### 3.5 Independence: required inputs and trusted reference, per rule
Each rule declares `requiredInputs()` and its `reference`. Reliability and trust are judged only against these.
| Rule | Required inputs (must be reliable for PASS/FAIL) | Comparison reference (must be trusted for FAIL) | What does **not** affect it |
|---|---|---|---|
| CHEQUE_SERIES | OCR cheque number (not reliability-flagged); operator-confirmed account | Provider cheque-book ranges | payee, date, IFSC, file hash |
| ACCOUNT_STATUS | Operator-confirmed account | Provider account record | cheque number, payee, date, IFSC, file hash |
| CHEQUE_DATE | Operator-confirmed date | `DatePolicy` + clock (trusted even while the policy is a development assumption; that only caps severity) | account, payee, cheque number, IFSC, file hash |
| PAYEE_MATCH | Operator-confirmed payee; at least one expected payee | Expected payee (`OPERATOR_PROVIDED` or provider permitted-payee list) | account (except to fetch the mock payee list), date, cheque number, IFSC, file hash |
| DUPLICATE (a) | File SHA-256 | Other cheque rows (exact hash equality is trusted) | everything else, including account confirmation |
| DUPLICATE (b) | OCR cheque number (not flagged); operator-confirmed account (and its provider bank code) | Other **completed validation runs whose own cheque number was reliable and whose account was confirmed** | payee, date, IFSC; check (a) |
| IFSC_BANK | OCR IFSC (not reliability-flagged); for the account comparison also the confirmed account | IFSC reference list; confirmed account's registered IFSC | payee, date, cheque number, file hash |
The context builder exposes shared read-only facts (the OCR view, current confirmations, resolved account or its unresolved reason). Each rule interprets them for itself; **no rule reads another rule's result**. Where a rule has independent sub-checks (DUPLICATE (a)/(b), IFSC_BANK reference-only vs account comparison), a failure of one sub-check's input never hides another sub-check's result.

---

## 4. Human confirmation mechanism (decision 4)

Confirmable fields: `ACCOUNT_NUMBER`, `PAYEE_NAME`, `CHEQUE_DATE` (each with an OCR counterpart) and `EXPECTED_PAYEE` (operator-entered, no OCR counterpart). Writes are ADMIN/OPERATOR only; the cheque must be `OCR_COMPLETED`.

| Action | Effect | Status |
|---|---|---|
| `CONFIRM_AS_READ` | The **server** copies the current OCR value as the confirmed value (the client cannot send it). 409 if OCR has no value. | `CONFIRMED_AS_READ` |
| `CORRECT` | Operator supplies the value (allowed even if OCR found nothing); validated per field. | `CORRECTED` |
| `MARK_UNREADABLE` | Operator states the field cannot be determined. No value. | `MARKED_UNREADABLE` |
| none yet | Initial state. | `UNCONFIRMED` |

Every action appends a version; nothing is overwritten. Each row preserves the original OCR value, its confidence, status, verification label and OCR processing time, the confirmed value, the status, who and when. `PUT` carries `expectedVersion` (409 `CONFIRMATION_CONFLICT` on mismatch). Format checks: account number 9-18 digits; payee 2-100 chars of letters, spaces and `. ' -`; date `yyyy-MM-dd`, a real date within 20 years before and 1 year after the business date; expected payee as payee. Errors never echo the value. Confirmation does not change OCR data or `cheques.status`, and does not itself run validation. Runs record the confirmation versions they used, so later changes are detectable (`stale`).

---

## 5. Validation rules specification

Every rule follows section 3.4. "Missing" below always means `INCONCLUSIVE`.

### 5.1 CHEQUE_SERIES - cheque number and series
| | |
|---|---|
| Inputs and sources | OCR `chequeNumber` (`OCR_EVALUATED_RULE`, reliability flag per 3.2); resolved account (confirmed, 3.3); cheque-book ranges (`AUTHORITATIVE_DATA`, mock in development). |
| Logic | Number missing -> INCONCLUSIVE `CHEQUE_NUMBER_MISSING`. Account unresolved -> INCONCLUSIVE with the account reason code. Number reliability-flagged -> INCONCLUSIVE `CHEQUE_NUMBER_LOW_RELIABILITY` with `detail.inRange` indicative only. Otherwise number inside an `ISSUED` range -> PASS; inside a `CANCELLED` range -> FAIL `CHEQUE_SERIES_CANCELLED`; in no range -> FAIL `CHEQUE_NUMBER_OUT_OF_SERIES`. |
| Severity | WARNING (CRITICAL only per P4). |
| Codes | `CHEQUE_NUMBER_MISSING`, `ACCOUNT_NOT_CONFIRMED`, `ACCOUNT_MARKED_UNREADABLE`, `ACCOUNT_NOT_FOUND`, `ACCOUNT_AMBIGUOUS`, `CHEQUE_NUMBER_LOW_RELIABILITY`, `CHEQUE_NUMBER_OUT_OF_SERIES`, `CHEQUE_SERIES_CANCELLED`, `BANKING_DATA_UNAVAILABLE` |
| Mock data | Yes (cheque books). |

### 5.2 ACCOUNT_STATUS - account status
| | |
|---|---|
| Inputs and sources | Operator-confirmed `ACCOUNT_NUMBER` (`OPERATOR_CONFIRMED`); provider account record (`AUTHORITATIVE_DATA`). The OCR account number is **not** an input (suggestion only, shown as `detail.suggestionAvailable`). |
| Logic | Not confirmed / marked unreadable -> INCONCLUSIVE. More than one match -> INCONCLUSIVE `ACCOUNT_AMBIGUOUS`. Confirmed number not in provider data -> FAIL `ACCOUNT_NOT_FOUND`. `ACTIVE` -> PASS. `CLOSED` -> FAIL `ACCOUNT_CLOSED`. `FROZEN` -> FAIL `ACCOUNT_FROZEN`. |
| Severity | WARNING (CRITICAL only per P4; with mock data never). |
| Codes | `ACCOUNT_NOT_CONFIRMED`, `ACCOUNT_MARKED_UNREADABLE`, `ACCOUNT_AMBIGUOUS`, `ACCOUNT_NOT_FOUND`, `ACCOUNT_CLOSED`, `ACCOUNT_FROZEN`, `BANKING_DATA_UNAVAILABLE` |
| Mock data | Yes (accounts). |

### 5.3 CHEQUE_DATE - issue date, future-dated, expired (decision 3)
Terms used identically in code, API and UI: **issue date** = the date written on the cheque (operator-confirmed value); **business date** = today from the injected clock in the configured time zone; **future-dated** = issue date after business date + `tolerance-days`; **expired** = business date after issue date + `validity-months`.
| | |
|---|---|
| Inputs and sources | Operator-confirmed `CHEQUE_DATE` (`OPERATOR_CONFIRMED`); `DatePolicy` and clock (`SYSTEM_CLOCK_CONFIG`). The OCR date is a suggestion only (`detail.ocrDateAvailable`). |
| Logic | Not confirmed -> INCONCLUSIVE `CHEQUE_DATE_NOT_CONFIRMED`; marked unreadable -> INCONCLUSIVE `CHEQUE_DATE_MARKED_UNREADABLE`. Future-dated (when policy disallows) -> FAIL `CHEQUE_FUTURE_DATED`. Expired -> FAIL `CHEQUE_EXPIRED`. Otherwise PASS. Validity length, tolerance and whether future-dated cheques fail all come from policy, not code. Day/month ambiguity is never guessed; the operator confirms or corrects. |
| Severity | WARNING. **No CRITICAL until the business date policy is confirmed [Q-1]** (`policy-confirmed.CHEQUE_DATE`, default `false`). |
| Policy block in every date result | `policy: { id: "IN-DEFAULT-3M", status: "DEVELOPMENT_ASSUMPTION" }`. The UI shows "Date policy is a development assumption, not confirmed by MassMutual." Code `DATE_POLICY_UNCONFIRMED` is present while unconfirmed, and keeps `manualReview = true`. |
| Codes | `CHEQUE_DATE_NOT_CONFIRMED`, `CHEQUE_DATE_MARKED_UNREADABLE`, `CHEQUE_FUTURE_DATED`, `CHEQUE_EXPIRED`, `DATE_POLICY_UNCONFIRMED` |
| Mock data | No. |

### 5.4 PAYEE_MATCH - payee name matching (decision 2)
| | |
|---|---|
| Expected payee sources | (a) operator-entered `EXPECTED_PAYEE` (`OPERATOR_PROVIDED`); (b) permitted payees of the resolved mock account (`AUTHORITATIVE_DATA`). Both used if present (best score wins). Never invented or inferred. |
| Cheque payee | Operator-confirmed `PAYEE_NAME` (`OPERATOR_CONFIRMED`). An unconfirmed OCR payee is `OCR_UNVERIFIED`. |
| Logic | No expected payee from (a) or (b) -> NOT_APPLICABLE `PAYEE_NO_EXPECTED_VALUE`. Expected payee exists but the cheque payee is not confirmed -> INCONCLUSIVE `PAYEE_NOT_CONFIRMED`, with an **indicative** similarity from the OCR text in `detail` and, if it is below the partial threshold, code `PAYEE_POSSIBLE_MISMATCH_UNCONFIRMED` - **never a FAIL**. Marked unreadable -> INCONCLUSIVE. Confirmed payee: normalise both names (upper-case, drop punctuation, titles `MR/MRS/MS/DR/SHRI/M/S`, `OR BEARER/ORDER`, collapse spaces), token-wise edit-distance similarity (initial-vs-full-name aware, order tolerant), best over expected names: `>= payee-match-threshold` PASS; between thresholds FAIL `PAYEE_PARTIAL_MATCH`; below `payee-partial-threshold` FAIL `PAYEE_MISMATCH`. |
| Severity | WARNING, never CRITICAL. |
| Stored | Similarity score only; never the names, in results or logs. |
| Mock data | Optional (permitted-payee list). |

### 5.5 DUPLICATE - duplicate cheque detection (decision 6)
Exactly two initial checks. Bank-register matching and perceptual image hashing are **deferred** (section 14, D-1 and D-2). Every match returns a reference to the matching record.
| Check | Inputs and sources | Logic | Outcome and reference |
|---|---|---|---|
| (a) Exact file | `cheques.file_sha256` (`INTERNAL_RECORD`). Always runs. | Another cheque row (different id) with the same SHA-256. | FAIL `DUPLICATE_FILE_SHA256`; `references: [{type:"CHEQUE", id, matchedOn:"FILE_SHA256"}]` (up to 10). |
| (b) Cheque reference, within the system | Key = **bank code + confirmed account + cheque number**. Bank code = first 4 characters of the *provider account record's* IFSC (`AUTHORITATIVE_DATA`), not OCR. Account = confirmed (3.3). Cheque number = OCR (`OCR_EVALUATED_RULE`, reliability flag per 3.2). Searched in the latest completed validation runs of *other* cheques (`INTERNAL_RECORD`). | Account unresolved -> INCONCLUSIVE with the account reason. Cheque number missing or flagged -> INCONCLUSIVE (`CHEQUE_NUMBER_MISSING` / `CHEQUE_NUMBER_LOW_RELIABILITY`; `detail.indicativeMatch` may be set). Otherwise: a match on the full key in a *trusted* prior run (see reference trust below) -> FAIL `DUPLICATE_CHEQUE_REFERENCE`; no trusted match but a matching prior run whose number was flagged -> INCONCLUSIVE with `detail.indicativeMatch`; no match at all -> PASS. | FAIL with `references: [{type:"CHEQUE", id, matchedOn:"CHEQUE_REFERENCE"}]`. |
Overall DUPLICATE outcome: FAIL if **either** check FAILs (codes and references of both are listed) - an INCONCLUSIVE (b) never masks a FAIL from (a), and an unconfirmed account or flagged cheque number never prevents (a) from reporting a duplicate file; else INCONCLUSIVE if (b) is INCONCLUSIVE (and (a) found nothing); else PASS. The `manualReview` flag and INCONCLUSIVE codes of (b) are recorded on the DUPLICATE result only.
Reference trust for (b): a prior cheque counts as a matching reference only if its latest completed run had a confirmed account and a reliable (non-flagged) cheque number (`resolved_cheque_number_reliable = true`). A prior run with a flagged number is not trusted as a reference, so it cannot cause a FAIL; it may add `detail.indicativeMatch` and make the result INCONCLUSIVE.
Severity: FAIL is WARNING (CRITICAL for (b) only per P4 [Q-4]); with the initial configuration a reliably established duplicate is an ordinary FAIL, not critical. Rules: a cheque never matches itself, so re-validation is safe; runs for one account are serialised with a transaction-level advisory lock on the account ref, so two concurrent uploads of the same cheque cannot both pass. Limitation (documented, not hidden): check (b) can only see cheques that have already been validated with a confirmed account; check (a) covers all uploads. The legacy `uq_cheques_account_number` is not used because M5 never writes `cheques.cheque_number/account_id`.
Mock data: none needed. Tests create their own other-cheque and run fixtures in the test database; no mock bank register exists.

### 5.6 IFSC_BANK - IFSC reference and consistency
| | |
|---|---|
| Inputs and sources | OCR `ifsc` (`OCR_EVALUATED_RULE`, reliability flag per 3.2); IFSC reference record (`AUTHORITATIVE_DATA`); registered IFSC of the confirmed account (`AUTHORITATIVE_DATA`); OCR `bankName` (`OCR_PROXY`, informational only). |
| Logic | IFSC missing -> INCONCLUSIVE `IFSC_MISSING`. Strict format `^[A-Z]{4}0[A-Z0-9]{6}$` is re-checked (never the relaxed rule); a value that fails it is a data anomaly -> `ERROR`. IFSC reliability-flagged -> INCONCLUSIVE `IFSC_LOW_RELIABILITY`. Account confirmed and its registered IFSC differs from the cheque IFSC -> FAIL `IFSC_ACCOUNT_MISMATCH` (or `IFSC_BANK_CODE_MISMATCH` if only the first four characters differ). Account confirmed and equal -> PASS. No confirmed account: bank code absent from the reference -> INCONCLUSIVE `IFSC_NOT_IN_REFERENCE`; present -> PASS (reference check only). The OCR bank-name proxy never produces a FAIL or PASS: a disagreement only adds the informational code `BANK_NAME_NOT_CORROBORATED`. |
| Severity | WARNING, never CRITICAL (character-level IFSC accuracy was never measured; M3.7-2 measured format detection and prefix consistency only). |
| Codes | `IFSC_MISSING`, `IFSC_LOW_RELIABILITY`, `IFSC_NOT_IN_REFERENCE`, `IFSC_ACCOUNT_MISMATCH`, `IFSC_BANK_CODE_MISMATCH`, `BANK_NAME_NOT_CORROBORATED`, `ACCOUNT_NOT_CONFIRMED` (info), `BANKING_DATA_UNAVAILABLE` |
| Mock data | Yes (IFSC reference, account IFSC). |

### 5.7 Missing or unconfirmed input behaviour (identical principle for all rules)
| Missing / unconfirmed input | CHEQUE_SERIES | ACCOUNT_STATUS | CHEQUE_DATE | PAYEE_MATCH | DUPLICATE | IFSC_BANK |
|---|---|---|---|---|---|---|
| OCR cheque number absent or flagged | INCONCLUSIVE | - | - | - | (b) INCONCLUSIVE | - |
| Account not confirmed / unreadable | INCONCLUSIVE | INCONCLUSIVE | - | - | (b) INCONCLUSIVE | reference-only check |
| Date not confirmed | - | - | INCONCLUSIVE | - | - | - |
| Payee not confirmed | - | - | - | INCONCLUSIVE (NOT_APPLICABLE if no expected payee) | - | - |
| OCR IFSC absent or flagged | - | - | - | - | - | INCONCLUSIVE |
| Banking data unavailable | INCONCLUSIVE | INCONCLUSIVE | - | permitted-payee list skipped (operator expected payee still used) | (b) INCONCLUSIVE; (a) unaffected | INCONCLUSIVE for reference lookups |
Each missing or unreliable input produces INCONCLUSIVE and a manual-review requirement **only in the rules in its row**; every other rule keeps its own PASS, FAIL, NOT_APPLICABLE or INCONCLUSIVE result unchanged (P1a, table 3.5). Never FAIL from missing or unverified input, never fraud.

---

## 6. Mock banking data and provider interface (decision 7)

### 6.1 Separation and readiness
- `BankingDataProvider` is the only door rules use: `findAccountByNumber`, `permittedPayees(accountRef)`, `chequeBooks(accountRef)`, `ifscRecord(ifsc)`, `sourceId()`. It returns immutable domain records (no JPA types). Outages raise `BankingDataUnavailableException` -> `INCONCLUSIVE BANKING_DATA_UNAVAILABLE`, never FAIL.
- `MockBankingDataProvider` is `@Profile({"dev","test"})` and `@ConditionalOnProperty(app.banking.provider=mock)`. Elsewhere no provider bean exists and banking-dependent rules report `BANKING_DATA_UNAVAILABLE`. Startup fails if a non-dev/test profile sets the mock provider.
- The provider interface is ready for a future approved integration: a new class plus configuration, no rule changes. A **provider contract test suite** (unknown account returns empty not an exception; ranges are inclusive; outage is an exception) runs against the mock now and must pass for any future provider before it is enabled. No real integration is designed or built [Q-10].
- Results carry `banking_source`; the UI shows a "Mock banking data" badge when it is `MOCK`.

### 6.2 Content (fictional only)
- Tables (seed location only, section 7.2): `mock_accounts`, `mock_account_payees`, `mock_cheque_books`, `mock_ifsc_reference`. **No bank register, stop-payment or returned-cheque data** (deferred, D-1).
- Accounts use a reserved all-digit test range (12 digits, e.g. `9999 0000 0001...`) with obviously generic names (`MOCK HOLDER ONE`, `TEST PAYEE ALPHA`). No MassMutual customer, no real person, no real account.
- IFSCs reuse only the four supported real *bank codes* where tests need them (`UTIB`, `CNRB`, `ICIC`, `SYNB`) with a fake branch part (`UTIB0MOCK01`), so they cannot be mistaken for real branches.
- Scenario coverage: ACTIVE, CLOSED and FROZEN accounts; issued and cancelled cheque books (inclusive boundaries); accounts with and without permitted payees (including a joint-style entry); one account per supported bank; an IFSC absent from the reference; an account whose registered IFSC differs in branch only and one differing in bank code. "Ambiguous account" is tested with a provider test double, not seed data.
- No cheque images are created (synthetic or otherwise). Tests use scripted OCR views and invented strings, as in M4.
- Parameterised queries only; nothing from the provider is logged beyond counts and codes.

---

## 7. Database design (additive; V1-V5 untouched)

### 7.1 `database/migrations/V6__validation_engine.sql` (all environments)
```
cheque_field_confirmations                         -- append-only history
  id UUID PK
  cheque_id UUID NOT NULL REFERENCES cheques(id)
  field VARCHAR(20) NOT NULL CHECK IN ('ACCOUNT_NUMBER','PAYEE_NAME','CHEQUE_DATE','EXPECTED_PAYEE')
  version INT NOT NULL, is_current BOOLEAN NOT NULL
  ocr_value TEXT, ocr_confidence NUMERIC(4,3), ocr_field_status VARCHAR(20), ocr_verification VARCHAR(30), ocr_processed_at TIMESTAMPTZ
                                                    -- original OCR snapshot (NULL for EXPECTED_PAYEE / nothing read)
  confirmation_status VARCHAR(20) NOT NULL CHECK IN ('CONFIRMED_AS_READ','CORRECTED','MARKED_UNREADABLE')
  confirmed_value TEXT                              -- NULL iff MARKED_UNREADABLE
  confirmed_by UUID NOT NULL REFERENCES users(id), confirmed_at TIMESTAMPTZ NOT NULL
  UNIQUE (cheque_id, field, version);  UNIQUE INDEX (cheque_id, field) WHERE is_current

validation_runs                                     -- append-only history
  id UUID PK, cheque_id UUID NOT NULL REFERENCES cheques(id), run_number INT NOT NULL
  status VARCHAR(20) NOT NULL                        -- COMPLETED | FAILED (technical)
  overall VARCHAR(30), critical_failure BOOLEAN NOT NULL DEFAULT false, manual_review_required BOOLEAN NOT NULL DEFAULT false
  banking_source VARCHAR(20)                         -- MOCK | NONE | (future) approved source id
  rules_version VARCHAR(20) NOT NULL, date_policy_id VARCHAR(40), date_policy_status VARCHAR(30)
  ocr_processed_at TIMESTAMPTZ
  inputs_snapshot JSONB                              -- field -> {confirmationId, version, status}; NO values
  resolved_account_ref VARCHAR(64), resolved_cheque_number VARCHAR(20), resolved_bank_code CHAR(4)   -- duplicate-reference key
  resolved_cheque_number_reliable BOOLEAN NOT NULL DEFAULT false   -- true only if the number was not reliability-flagged
  requested_by UUID REFERENCES users(id), started_at TIMESTAMPTZ, completed_at TIMESTAMPTZ
  UNIQUE (cheque_id, run_number)
  INDEX (resolved_bank_code, resolved_account_ref, resolved_cheque_number) WHERE status='COMPLETED' AND resolved_cheque_number_reliable

validation_results
  id UUID PK, run_id UUID NOT NULL REFERENCES validation_runs(id) ON DELETE CASCADE
  rule VARCHAR(30) NOT NULL, outcome VARCHAR(20) NOT NULL, severity VARCHAR(10) NOT NULL, manual_review BOOLEAN NOT NULL
  codes JSONB NOT NULL, evidence JSONB NOT NULL, policy JSONB, refs JSONB, detail JSONB
  UNIQUE (run_id, rule)

CREATE INDEX idx_cheques_file_sha256 ON cheques (file_sha256);
```
- The confirmation table is the only place that stores account numbers and payee names (needed to preserve original and confirmed values). They are never logged or written to audit rows. Plaintext like the existing OCR payload; at-rest encryption/retention is open [Q-9].
- Runs and results store codes, scores, booleans, opaque ids and references only.
- `cheques.status` and all V1-V5 objects are unchanged.

### 7.2 `database/seed/V7__mock_banking_data.sql` (dev/test only; absent in production)
```
mock_accounts        (account_ref PK, account_number UNIQUE, ifsc, holder_name, status ACTIVE|CLOSED|FROZEN, opened_on, closed_on)
mock_account_payees  (account_ref FK, payee_name)
mock_cheque_books    (id, account_ref FK, series_start CHAR(6), series_end CHAR(6), status ISSUED|CANCELLED, issued_on)
mock_ifsc_reference  (ifsc PK, bank_code CHAR(4), bank_name, branch_name)
```
Read through `NamedParameterJdbcTemplate`, not JPA entities, so `ddl-auto: validate` in production never looks for them.

---

## 8. Configuration (no secrets; no business policy hard-coded in Java)
```
app.validation.time-zone: Asia/Kolkata
app.validation.date-policy:
  id: IN-DEFAULT-3M
  jurisdiction: IN
  validity-months: 3              # DEVELOPMENT ASSUMPTION [Q-1]
  future-dated-allowed: false     # DEVELOPMENT ASSUMPTION [Q-1]
  tolerance-days: 0               # DEVELOPMENT ASSUMPTION [Q-1]
app.validation.policy-confirmed:  # CRITICAL severity requires true (P4). ALL MUST SHIP AS false until MassMutual confirms [Q-1, Q-4]; only tests may override
  CHEQUE_DATE: false
  CHEQUE_SERIES: false
  ACCOUNT_STATUS: false
  DUPLICATE: false
app.validation.min-field-confidence: 0.90
app.validation.payee-match-threshold: 0.92      # [Q-3]
app.validation.payee-partial-threshold: 0.75    # [Q-3]
app.banking.provider: mock        # 'none' outside dev/test
```
A startup warning is logged while any `policy-confirmed` flag is false in a non-dev profile.

---

## 9. API contract and operator flow

### 9.1 Flow
1. Upload (M2) -> OCR completes (M4).
2. In the cheque's modal the operator sees, for account number, payee name and cheque date, the OCR reading (labelled unverified) with confidence, and the actions *Confirm as read*, *Correct*, *Cannot read*; a masked account suggestion may appear; the operator may enter an *Expected payee*.
3. The operator runs **Validate**. Only current confirmations are used; unconfirmed fields give INCONCLUSIVE, never FAIL.
4. The results show each rule with outcome, plain-language reasons, evidence labels ("operator confirmed", "OCR, unverified", "mock banking data"), duplicate references, the date-policy label and a manual-review banner, with the standing note *"Validation results are not a fraud assessment or an approval decision."*
5. Any later confirmation change marks the last run **stale** until validation is re-run.

### 9.2 Endpoints (`/api/v1`, JWT, standard error envelope)
| Method | Path | Roles | Purpose |
|---|---|---|---|
| GET | `/cheques/{id}/confirmations` | any authenticated | Per field: OCR snapshot, current confirmation (status, value, who, when, version), and for the account an optional masked `suggestion`. |
| PUT | `/cheques/{id}/confirmations/{field}` | ADMIN, OPERATOR | Body `{ "action": "CONFIRM_AS_READ" \| "CORRECT" \| "MARK_UNREADABLE", "value"?, "expectedVersion" }`; `field` in `ACCOUNT_NUMBER, PAYEE_NAME, CHEQUE_DATE, EXPECTED_PAYEE`. Appends a version. |
| GET | `/cheques/{id}/confirmations/{field}/history` | ADMIN, REVIEWER | All versions, newest first. |
| POST | `/cheques/{id}/validation` | ADMIN, OPERATOR | Run all six rules (no body). 200 with the new run. |
| GET | `/cheques/{id}/validation` | any authenticated | Latest run with `stale` flag, or `{status:"NOT_RUN"}`. |
| GET | `/cheques/{id}/validation/history` | ADMIN, REVIEWER | All runs, newest first. |

Errors: 404 unknown cheque; 409 `OCR_NOT_COMPLETED`; 409 `NO_OCR_VALUE_TO_CONFIRM`; 409 `CONFIRMATION_CONFLICT`; 400 `CONFIRMATION_VALUE_INVALID` / `CONFIRMATION_ACTION_INVALID` (value never echoed); 403 for REVIEWER on writes; 401 anonymous. A banking-data outage does not fail the request: the run completes with INCONCLUSIVE results.

Validation response (invented values):
```json
{
  "chequeId": "...", "runNumber": 2, "status": "COMPLETED", "stale": false,
  "overall": "NEEDS_REVIEW", "criticalFailure": false, "manualReviewRequired": true,
  "bankingSource": "MOCK", "ocrProcessedAt": "...", "rulesVersion": "m5.final",
  "results": [
    { "rule": "ACCOUNT_STATUS", "outcome": "PASS", "severity": "INFO", "manualReview": false, "codes": [],
      "evidence": [ {"input":"accountNumber","source":"OPERATOR_CONFIRMED"}, {"input":"accountRecord","source":"AUTHORITATIVE_DATA"} ] },
    { "rule": "CHEQUE_DATE", "outcome": "FAIL", "severity": "WARNING", "manualReview": true, "codes": ["CHEQUE_EXPIRED","DATE_POLICY_UNCONFIRMED"],
      "evidence": [ {"input":"chequeDate","source":"OPERATOR_CONFIRMED"}, {"input":"policy","source":"SYSTEM_CLOCK_CONFIG"} ],
      "policy": { "id":"IN-DEFAULT-3M", "status":"DEVELOPMENT_ASSUMPTION" } },
    { "rule": "PAYEE_MATCH", "outcome": "INCONCLUSIVE", "severity": "INFO", "manualReview": true,
      "codes": ["PAYEE_NOT_CONFIRMED","PAYEE_POSSIBLE_MISMATCH_UNCONFIRMED"],
      "evidence": [ {"input":"payeeName","source":"OCR_UNVERIFIED","ocrConfidence":0.81}, {"input":"expectedPayee","source":"OPERATOR_PROVIDED"} ],
      "detail": {"indicativeSimilarity": 0.58} },
    { "rule": "DUPLICATE", "outcome": "FAIL", "severity": "WARNING", "manualReview": true, "codes": ["DUPLICATE_FILE_SHA256"],
      "evidence": [ {"input":"fileSha256","source":"INTERNAL_RECORD"} ],
      "references": [ {"type":"CHEQUE","id":"...","matchedOn":"FILE_SHA256"} ] }
  ]
}
```
No field named decision, approved, rejected, risk or fraud. OCR confidence appears only inside `evidence`. Audit rows (`audit_logs`, values never recorded): `FIELD_CONFIRMED` / `FIELD_CORRECTED` / `FIELD_MARKED_UNREADABLE` with `{field, version, status}`; `VALIDATION_COMPLETED` with `{runNumber, overall, criticalFailure, outcomes}`; each with user id and IP like existing entries. Trigger: explicit endpoint, as in M4; nothing in `OcrService` changes, and the frontend never auto-runs validation before confirmation.

---

## 10. Frontend scope (existing modal only)
- Confirmation section: the three OCR-backed fields plus expected payee, status chips (Unconfirmed / Confirmed as read / Corrected / Cannot read), masked account suggestion with an explicit "Use this" (which performs `CONFIRM_AS_READ`), conflict message.
- Validation section: run/re-run button, per-rule rows, evidence labels, duplicate references (cheque id), date-policy "development assumption" label, "Mock banking data" badge, stale and manual-review banners.
- REVIEWER: read-only. Upload and OCR UI and tests unchanged.

---

## 11. Test plan

**Rule unit tests (no Spring, fixed `Clock`), table-driven; every case asserts outcome, severity, codes, `manualReview` and evidence**
- CHEQUE_SERIES: inside/outside range, inclusive boundaries, cancelled range, number missing, number flagged (Canara / confidence < 0.90 / longer run) -> INCONCLUSIVE with indicative `inRange`, account unconfirmed / unreadable / not found / ambiguous, provider unavailable.
- ACCOUNT_STATUS: active, closed, frozen, confirmed-not-found, ambiguous, unconfirmed -> INCONCLUSIVE, **OCR account number never used when unconfirmed** (even when it matches a real mock account exactly), suggestion present/absent.
- CHEQUE_DATE: today, tomorrow, within tolerance, exactly at the validity boundary on both sides (month-end, leap day), expired, IST/UTC midnight edge, unconfirmed and unreadable -> INCONCLUSIVE, **changing policy via configuration changes the outcome with no code change**, severity stays WARNING under the shipped configuration, CRITICAL only in a **test-only** configuration with `policy-confirmed.CHEQUE_DATE=true` and qualified inputs.
- **Shipped-configuration test:** loads the real `application.yml` (default and dev profiles) and asserts every `policy-confirmed.*` flag is `false`, so `criticalFailure` is `false` for any run; test overrides (S11 and the date case above) exist only in test resources or `@TestPropertySource`, never in main configuration.
- PAYEE_MATCH: exact, case/punctuation/title, initials, reordered tokens, partial, mismatch, empty; no expected payee -> NOT_APPLICABLE; expected from operator only / mock only / both; **unconfirmed OCR payee -> INCONCLUSIVE with indicative score, never FAIL or PASS**; confirmed mismatch FAIL WARNING, never CRITICAL even with every flag true.
- DUPLICATE: (a) same SHA-256 returns the matching cheque id; (b) same bank code + confirmed account + number returns the matching cheque id; different bank code, account or number -> no match; self-exclusion on re-run; account unresolved / number missing / number flagged -> INCONCLUSIVE; combined outcome logic; **concurrent runs** (two threads, one reports the duplicate); no register or perceptual-hash code path exists.
- IFSC_BANK: valid and in reference -> PASS; confirmed account with equal / differing IFSC / differing bank code; letter-O in 5th position rejected; lowercase; wrong length; unknown bank code -> INCONCLUSIVE; flagged IFSC -> INCONCLUSIVE; bank-name proxy disagreement only adds the informational code; never CRITICAL.

**Invariant tests over all six rules**
- Missing or unverified OCR input never yields FAIL in the rule that requires it (parameterised over every OCR field being absent, low-confidence, unverified and flagged).
- `EvidenceGuard` (per rule): a rule's own unqualified required input cannot support its PASS/FAIL; a FAIL always has reliable own inputs **and** a trusted reference; CRITICAL is impossible with the initial configuration while an ordinary FAIL (WARNING) still occurs; a rule that violates a principle is rewritten and flagged `GUARD_DOWNGRADED`, and a normal-path test fails if that ever happens.
- **Independence (metamorphic) test:** for each rule R, evaluate a base context, then mutate every input that R does *not* declare in `requiredInputs()` (absent, flagged, unconfirmed, provider outage) and assert R's result is identical (outcome, severity, codes, manualReview, evidence, references). Run for all six rules and both DUPLICATE sub-checks.
- **Aggregation test:** the run's `results` contain exactly what each rule produced; `overall`, `criticalFailure` and `manualReviewRequired` are derived afterwards and changing them in a test double never alters a rule result.

**Cross-rule isolation scenarios (each asserts every rule's outcome, severity, codes and manualReview)**
| # | Scenario | Expected |
|---|---|---|
| S1 | **Payee unconfirmed (OCR payee present, expected payee supplied) + exact file duplicate of another cheque** | PAYEE_MATCH = INCONCLUSIVE (`PAYEE_NOT_CONFIRMED`, indicative score only, manualReview true). DUPLICATE = **FAIL**, severity WARNING, `DUPLICATE_FILE_SHA256`, references the matching cheque id, manualReview true. `criticalFailure = false`; `overall = NEEDS_REVIEW`. The duplicate FAIL is not downgraded or hidden by the unconfirmed payee. |
| S2 | Payee unconfirmed + confirmed account + same bank code/account/number as another cheque with a reliable number | PAYEE_MATCH INCONCLUSIVE; DUPLICATE (b) FAIL WARNING `DUPLICATE_CHEQUE_REFERENCE` with reference; ACCOUNT_STATUS evaluated independently from provider data. |
| S3 | Account unconfirmed + date confirmed and expired | ACCOUNT_STATUS, CHEQUE_SERIES, DUPLICATE (b) INCONCLUSIVE (account reason); CHEQUE_DATE = **FAIL** WARNING `CHEQUE_EXPIRED` + `DATE_POLICY_UNCONFIRMED`; DUPLICATE (a) still evaluated; IFSC reference-only check still runs. |
| S4 | Account unconfirmed + exact file duplicate | DUPLICATE = FAIL (a); its (b) part INCONCLUSIVE recorded on the same result without removing the FAIL. |
| S5 | Flagged cheque number (Canara) + confirmed account closed + confirmed date within window + valid IFSC | CHEQUE_SERIES and DUPLICATE (b) INCONCLUSIVE (`CHEQUE_NUMBER_LOW_RELIABILITY`); ACCOUNT_STATUS = FAIL WARNING `ACCOUNT_CLOSED`; CHEQUE_DATE = PASS; IFSC_BANK evaluated on its own inputs. |
| S6 | Banking provider outage + confirmed date expired + exact file duplicate | ACCOUNT_STATUS, CHEQUE_SERIES, IFSC account/reference comparisons INCONCLUSIVE `BANKING_DATA_UNAVAILABLE`; CHEQUE_DATE FAIL; DUPLICATE (a) FAIL; PAYEE_MATCH uses only the operator-provided expected payee. |
| S7 | OCR IFSC absent + everything else reliable and passing | IFSC_BANK INCONCLUSIVE (`IFSC_MISSING`); the other five rules keep their PASS results and manualReview false. |
| S8 | One rule throws | That rule = ERROR (manualReview true); the other five results are unchanged. |
| S9 | Prior matching cheque's run had a flagged cheque number | DUPLICATE (b) does not FAIL (untrusted reference): INCONCLUSIVE with `detail.indicativeMatch`; (a) unaffected. |
| S10 | All six rules reliable, using the **initial (shipped) configuration**: account CLOSED, confirmed date expired, cheque number out of series, duplicate cheque reference, confirmed payee mismatch, IFSC differing from the account's registered IFSC | Every rule returns an ordinary FAIL with severity WARNING and manualReview true; `criticalFailure = false`; `overall = NEEDS_REVIEW`; no rule is suppressed. |
| S11 | **TEST-ONLY CONFIGURATION - never shipped.** Same inputs as S10 with the test property override `policy-confirmed.DUPLICATE=true` and a non-mock banking-source stub (DUPLICATE (b) takes its bank code from the provider record) | Only DUPLICATE (b) becomes CRITICAL; PAYEE_MATCH and IFSC_BANK stay WARNING (never critical); the other rules stay WARNING because their flags remain false; `criticalFailure = true` in this test only. Purpose: prove the gate works and is isolated per rule, without enabling it anywhere. |
| S12 | Re-validate after the operator confirms the payee | PAYEE_MATCH now evaluates (PASS/FAIL per similarity); every other rule's result is identical to the previous run's; run N+1 is appended and `stale` clears. |
- Every result has an `evidence` list covering each consequential input; manual-review flag follows P5.
- OCR confidence never changes an outcome except by setting the reliability flag; no response, log or audit text contains decision/approve/reject/fraud.

**Confirmation tests**
`CONFIRM_AS_READ` copies the server-side OCR value (client cannot supply it) and 409s when none exists; `CORRECT` validates per-field format and never echoes the value; `MARK_UNREADABLE` stores no value; history is append-only with the original OCR snapshot on every version; one current version per field (database constraint); `expectedVersion` conflicts 409; REVIEWER 403; anonymous 401; OCR not completed 409; audit rows exist and contain no values; a confirmation change after a run sets `stale: true`, a new run clears it; confirmation never changes `cheques.status`.

**Integration (SpringBootTest + MockMvc, real security chain)**
Roles and permissions, run history, failure isolation (one rule throws -> `ERROR` for it only), OCR GET and `cheques.status` unchanged, provider absent -> INCONCLUSIVE `BANKING_DATA_UNAVAILABLE`, startup failure for non-dev profile with the mock provider, logs and audit free of account, payee, date and cheque-number values, API contract matches section 9.

**Provider contract suite:** abstract tests run against the mock now and against any future provider before enabling.

**Postgres migration check (new):** run Flyway V1-V7 on a throwaway Postgres container, boot the repositories with `ddl-auto: validate`, and exercise inserts and selects on the new tables (closes the H2 gap behind the M4 length bug). Seed V7 is verified present only under the dev profile.

**Frontend (vitest):** confirmation actions and states, suggestion masking and explicit use, per-rule rows with evidence labels, date-policy label, stale and review banners, mock-data badge, duplicate reference display, reviewer read-only, error states.

**End to end (Docker, mock data only):** existing IDRBT originals through OCR as in M4 (no synthetic images), then confirm/correct fields and validate against each mock account scenario; counts and codes only in output.

**Regression:** M1-M4 suites (backend 52, frontend 24, AI service 34) green before and after.

---

## 12. Implementation sequence (each step ends green before the next)
1. V6 migration and seed V7; run both on a throwaway Postgres.
2. Domain model: `RuleResult`, enums, evidence model, `OcrView`, `DatePolicy`, `Clock`, configuration, `EvidenceGuard` with its invariant tests.
3. `BankingDataProvider`, contract suite, `MockBankingDataProvider`, profile guards.
4. Confirmation service, API, audit and tests.
5. Rules one at a time with their unit tests: IFSC_BANK, CHEQUE_DATE, ACCOUNT_STATUS, CHEQUE_SERIES, PAYEE_MATCH, DUPLICATE (advisory lock last).
6. `ValidationService`, persistence, stale detection, audit, controller, integration tests.
7. Frontend sections and tests.
8. Docker end-to-end on mock data; M1-M4 regression; update `docs/api-design.md`, `docs/database-design.md`, roadmap numbering.
9. M5 report; stop for approval.

---

## 13. Safeguards, risks and out of scope

Safeguards: additive migrations only; no change to OCR rules, FastAPI, `OcrService`, `cheques.status` or any existing data; no fraud scores; no approval or rejection; Spring Boot is the sole validation authority; M6 not started; no synthetic cheque images; no sensitive OCR or confirmed values in logs or audit rows.

Technical risks and mitigations:
1. **Review volume:** until operators confirm fields, most rules are INCONCLUSIVE and flagged. This is the intended safe behaviour; tuning is a product decision.
2. **Operator error:** a wrongly confirmed value becomes `OPERATOR_CONFIRMED` evidence. Mitigated by showing the OCR reading beside the control, preserving the original, the audit trail and the history endpoint; second-person review is a possible later control [Q-11].
3. **Canara cheque numbers (4/10 measured):** flagged inputs degrade series and duplicate checks to INCONCLUSIVE, never a false pass.
4. **No critical failures initially** (P4) is deliberate until MassMutual confirms policies; M8's hard gate would receive `criticalFailure = false` until then. This caps severity only: reliably established violations are still ordinary FAIL results with `manualReview = true` and are not suppressed.
5. **H2/Postgres divergence:** mitigated by the Postgres migration check.
6. **Duplicate races:** per-account advisory lock and concurrency test.
7. **Mock data mistaken for real:** seed-only tables, profile guard, startup fail-fast, `MOCK` badge, fake names and branch codes.
8. **Personal data exposure:** values never logged or audited; stored only in the confirmation table.
9. **Scope creep toward fraud or decisions:** contract tests forbid such fields; rule names describe policy checks.
10. **Stale results:** `inputs_snapshot` and the `stale` flag.

Out of scope: fraud, tamper, signature and anomaly scoring; composite risk; approve/reject/manual-review workflow; real banking integration; any change to OCR or the AI service; new synthetic images; deletion of data or files.

---

## 14. Open items

### 14.1 Business-policy questions requiring MassMutual confirmation
| ID | Question | Development assumption (configuration) | Effect until confirmed |
|---|---|---|---|
| Q-1 | Cheque validity period, future-dated treatment, tolerance days and jurisdiction. | 3 months, future-dated fails, 0 days, India. Labelled `DEVELOPMENT_ASSUMPTION`. | Date FAILs are WARNING only; never CRITICAL. |
| Q-2 | Source of the expected payee in production (operator entry, account payee list, transaction data) and whether payee matching is mandatory. | Operator-entered and/or mock permitted payees; otherwise NOT_APPLICABLE. | Rule NOT_APPLICABLE when no expected payee exists. |
| Q-3 | Payee similarity thresholds and name-normalisation rules (titles, joint accounts, trade names). | 0.92 match / 0.75 partial. | Payee FAILs are WARNING only. |
| Q-4 | Which findings are critical (account closed/frozen/not found, cancelled series, out of series, duplicate cheque reference, expired date) and which banking source must back them. | None critical. All `policy-confirmed` flags false. | `criticalFailure` is always false in M5; M8's hard gate has nothing to consume yet. Ordinary FAIL results (WARNING) are unaffected. |
| Q-5 | IFSC reference source (for example the public RBI IFSC master) and whether unknown bank codes are acceptable. | Mock reference; unknown = INCONCLUSIVE. | No production IFSC existence check. |
| Q-6 | Cheque-series semantics (6-digit numeric ranges per account; no MICR, city or series-prefix logic). | 6-digit ranges. | Other formats are INCONCLUSIVE. |
| Q-7 | Fate of the legacy US-style `bank_accounts` table and unused `cheques.account_id/cheque_number` columns. | Untouched. | None. |
| Q-8 | Add the **cheque number** to the confirmable fields? (Canara measured 4/10; other banks 99.0%.) | Not confirmable (not in the approved list). | Flagged numbers yield INCONCLUSIVE in series and duplicate rules. |
| Q-9 | Protection of stored personal data (confirmed account number and payee name, OCR payload): at-rest encryption, retention, who may view history. | Plaintext in the private Postgres volume; history visible to ADMIN and REVIEWER; no delete API. | Accepted for development only. |
| Q-10 | Real banking integration: system, contract, authentication and data-sharing approval. | None designed or built. | Mock only. |
| Q-11 | Whether confirmations need second-person approval and who may confirm. | Any ADMIN or OPERATOR; single step. | Operator error risk accepted for development. |

### 14.2 Deferred items (not in the initial M5)
| ID | Item |
|---|---|
| D-1 | Bank-register duplicate matching, stop-payment and returned-cheque checks (needs an approved banking source). |
| D-2 | Perceptual image-hash (near-duplicate image) detection, and whether it belongs to validation or fraud. |

---

## 15. Implementation notes (clarifications made while building; no approved rule changed)
- `BankingDataProvider.findAccountsByNumber` returns a list (so "ambiguous" is representable); `ifscRecord(ifsc)` returns the reference record for the IFSC's bank code (first four characters).
- Evidence entries also carry a `role` (INPUT, REFERENCE, INFORMATIONAL) and the source list has one extra value, `NOT_AVAILABLE`, used when an input does not exist (nothing read or confirmed). `NOT_AVAILABLE` is unqualified, like `OCR_UNVERIFIED`.
- CHEQUE_SERIES and DUPLICATE also declare `BANK_NAME` as an input: the Canara reliability flag of the cheque number depends on it, and the independence test proved it.
- New code `PRIOR_CHEQUE_NUMBER_UNRELIABLE` (duplicate check (b), untrusted prior run).
- Scenario S7: the date result keeps `manualReview = true` because the date policy is unconfirmed (5.3); the other four PASS results have review false.
- `validation_runs.resolved_bank_code` is `CHAR(4)` in PostgreSQL; the JPA mapping uses a CHAR type so schema validation passes (H2 could not catch this; the real-PostgreSQL start-up did).
- Additive code outside the new package: `ChequeRepository.findIdsByFileSha256` (read-only query); `application.yml` and `application-dev.yml` gained the `app.validation` / `app.banking` blocks; `database/checks/m5_postgres_constraints.sql` is a re-runnable constraint check for a throwaway PostgreSQL.
- Policy flags: every `policy-confirmed` flag ships `false`, so `criticalFailure` is always false until MassMutual confirms a policy (Q-1, Q-4).
