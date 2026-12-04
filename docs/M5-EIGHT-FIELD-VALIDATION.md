# M5 — Eight-field validation

Spring Boot owns this logic (`validation/FieldComparisonService`, `FieldValidationService`); the Python AI service still only does OCR. It extends the existing
M5 module: the six M5 rules and their `PASS / FAIL` outcomes are unchanged, and the eight-field comparison runs in the same workflow (every M5 validation also
stores it). It makes **no decision**: no approval, rejection, payment, risk score or fraud probability. M6, M7, M8 and M9 are not changed.

## Result statuses

`MATCH · MISMATCH · PARTIAL_MATCH · INCONCLUSIVE · NOT_AVAILABLE · NOT_APPLICABLE · NOT_ASSESSED`

* No `MATCH` without a reference or an internal-consistency check. A missing reference is `NOT_AVAILABLE`, never `MISMATCH`.
* `NOT_APPLICABLE`: the check does not apply (self / bearer / cash cheque has no named payee).
* `NOT_ASSESSED`: a prerequisite is missing (figures-versus-words needs both; duplicate / historical lookups need a valid 6-digit cheque number and an account).
* An unconfirmed OCR reading below `app.validation.min-field-confidence` is **never evidence**: the row becomes `INCONCLUSIVE` and the explanation states the result it would otherwise have had.
* Operator-confirmed / corrected values always take precedence over OCR. The original OCR payload is never modified.

## The checks

| Group | Check | Reference | Notes |
|---|---|---|---|
| A | Account holder name (CRITICAL) | account-holder record of the matched bank account | Operator-entered (V17; OCR does not extract it). Compared only with the bank record, never with the payee. A printed name near the signature is not treated as ownership. Equal after normalising case/space/punctuation = `MATCH`; similar = `PARTIAL_MATCH`. |
| A | Account number (CRITICAL) | banking reference records | Leading zeros kept; only spaces and hyphens removed. Existence and status are reported only because the reference record contains them. |
| B | Cheque number (HIGH) | issued cheque series of the matched account | 6 digits, leading zeros kept. |
| B | Cheque date (HIGH) | configured date policy | Impossible dates, stale, post-dated, ambiguous formats. The policy is a configured assumption, not a verified bank policy (stated in every explanation unless `policy-confirmed` is set). |
| B | Bank name (CRITICAL) | bank of the IFSC / account | |
| B | IFSC (CRITICAL) | account's registered IFSC, bank code table | Format `AAAA0XXXXXX`. A valid IFSC does not prove the account exists or who owns it. |
| C | Payee name (HIGH) | operator's expected payee, else the account's permitted payees | Identical = `MATCH`; a close spelling variation is `PARTIAL_MATCH`, never a silent match. No reference = `NOT_AVAILABLE`. |
| C | Amount in figures (CRITICAL) | format rules | Valid plain / Indian / Western grouping, optional ₹ / Rs / `/-`. Ambiguous grouping is `INCONCLUSIVE`; malformed or ≤ 0 is `MISMATCH`. No authorized reference amount exists. |
| C | Amount in words (CRITICAL) | Indian numbering (lakh, crore) | Words are interpreted, never spell-corrected; unreadable = `INCONCLUSIVE`. |
| C | Figures versus words (CRITICAL) | this cheque | Differences are reported, never reconciled. |
| D | Repeated submission | other uploads with an identical file SHA-256 | |
| D | Duplicate cheque | this system's validated cheques + historical dataset | Exact = same bank + account + cheque number. Similar (same account, number one digit apart; or same number at the same bank for another account) = `PARTIAL_MATCH`. |
| D | Historical reference | historical dataset record for the same account + cheque number | Shows which fields agree / differ. The record is a comparison point, **never the expected value**. |


## Reference data and provenance

Four provenance levels are kept apart everywhere (database column `provenance`, API `referenceProvenance`, UI wording):
`BANK_VERIFIED`, `OPERATOR_CONFIRMED`, `VISUAL_TRANSCRIPTION`, `OCR_UNVERIFIED`. The banking provider today is the **mock** (fictional, dev/test only); no
real bank-verified source exists yet.

### The 112-cheque workbook (`validation-dataset/Cheque_Extracted_Attributes.xlsx`)

* It is an **AI visual transcription** of images, **not bank-verified, not ground truth, not an authorized banking database.**
* It is imported only by an explicit ADMIN call (`POST /api/v1/admin/reference-data/visual-transcription/import`, path from `app.reference-data.workbook-path`), read-only, idempotent, from the `All Cheques` sheet (the Development / Sealed Test sheets are subsets).
* Each row keeps its source filename and its split (`DEVELOPMENT` / `SEALED_TEST`) and its original cells verbatim (`source_row`).
* `UNCERTAIN`, `NOT_VISIBLE` and `[bracket]`-annotated values are stored as `NULL` (listed in `uncertain_fields`) so they can never be a confirmed reference. An ambiguous date is not kept.
* The account holder printed under the signature area is stored as a labelled printed name; it is **never** used as the account-holder reference.
* It is used only for duplicate detection and historical comparison, never as an expected payee or amount, and never tunes a threshold.

### Adding verified data later

`reference/ColumnMapping` maps a spreadsheet's headers to reference fields and `ReferenceDataImporter.importRows(dataset, provenance, mapping, rows)` loads them.
A bank-verified account-holder or issued-series source = another mapping with provenance `BANK_VERIFIED`; the comparison code does not change.
Real banking data still needs MassMutual's approval and a provider that passes `BankingDataProviderContract`.

## Sealed-test disclosure

The 30 sealed IDRBT test images were **visually inspected by Claude on 2026-12-01/02 at the owner's explicit request** to build the workbook. Their transcribed
values are therefore no longer blind. For this feature:

* no threshold, rule or matching behaviour was tuned on the sealed records;
* tests use only tiny hand-made rows and a hand-built workbook, never the real sealed records;
* any future evaluation that needs an untouched sealed set must account for this exposure.

## Persistence (V18)

`field_validation_runs` / `field_validation_results` are append-only. A run stores the extracted value, its basis, the reference, the normalized comparison value,
the evidence source, the reference provenance, the result and the explanation. Re-running with an unchanged outcome stores nothing new (`reused: true`); a change
(new confirmation, new reference data) stores the next run and keeps the old one. This stores extracted and reference values (account numbers are masked in the
reference), a deliberate exception to the earlier "runs store codes only" rule in the M5 design (§7.1), made because the audit trail must show what was compared.
Migrations: **V17** (account-holder confirmation field), **V18** (reference records + validation history). Neither is applied to the live database without approval.

## APIs

| Method | Path | Roles |
|---|---|---|
| `POST` | `/api/v1/cheques/{id}/field-validation` | OPERATOR (also runs with every M5 validation) |
| `GET` | `/api/v1/cheques/{id}/field-validation` | any signed-in role (204 when none) |
| `GET` | `/api/v1/cheques/{id}/field-validation/history` | ADMIN, REVIEWER |
| `GET` | `/api/v1/cheques/{id}/field-comparison` | any signed-in role (live, nothing stored) |
| `PUT` | `/api/v1/cheques/{id}/confirmations/ACCOUNT_HOLDER_NAME` | OPERATOR |
| `POST` | `/api/v1/admin/reference-data/visual-transcription/import`, `GET .../summary` | ADMIN |

## Historical dataset as the shared reference for all eight metrics (V20)

One service, `HistoricalComparison`, searches the imported historical cheque records for **all eight** metrics (one pass, deterministic order: split then file name,
duplicates impossible because a source file is imported once). Each metric gets its own `*_HISTORICAL` row, kept apart from the banking / policy / format row of the same
field, so a history match can never turn into banking verification. Every historical row stores the compared value, the reference value, the source cheque(s) and split
(`reference_source`), the provenance, the **match type** (`match_type`, V20) and an explanation.

| Metric | Historical row | How it matches | Result meaning |
|---|---|---|---|
| Account holder name | `ACCOUNT_HOLDER_HISTORICAL` | same account number, holder name **only where its role is established** (a name printed under the signature area is not) | NOT_AVAILABLE when no established holder exists (true for all 112 records today) |
| Account number | `ACCOUNT_NUMBER_HISTORICAL` | exact, leading zeros kept | MATCH = a historical image reference exists; says nothing about ownership or status |
| Payee name | `PAYEE_HISTORICAL` | same cheque reference first (MATCH / MISMATCH); else normalised name search over all records (MATCH exact, PARTIAL_MATCH similar) | a name on another cheque is a **historical match, not an authorization**; `PAYEE_NAME` (expected / permitted payee) stays NOT_AVAILABLE without an authorized reference. The payee and the account holder are never compared. |
| Amount in figures | `AMOUNT_FIGURES_HISTORICAL` | only against a record of the **same cheque reference** (same account + number) | another cheque's amount is never an expectation (NOT_AVAILABLE) |
| Amount in words | `AMOUNT_WORDS_HISTORICAL` | same cheque reference only; same wording MATCH, same amount in other words PARTIAL_MATCH, different amount MISMATCH | nothing is reconciled |
| Cheque date | `CHEQUE_DATE_HISTORICAL` | same cheque reference only | separate from the date **policy** row (`CHEQUE_DATE`) |
| Cheque number | `CHEQUE_NUMBER_HISTORICAL` | exact number; same account = `DUPLICATE_CANDIDATE` (MISMATCH, not proof of fraud), other account = `SAME_NUMBER_OTHER_ACCOUNT` (PARTIAL_MATCH, not a duplicate) | |
| Bank name & IFSC | `BANK_IFSC_HISTORICAL` | the pair: same IFSC and an agreeing bank name = MATCH; same IFSC with another bank = MISMATCH (`CONFLICT`); bank seen with another IFSC = PARTIAL_MATCH | does not prove an active branch or account |

Rules: UNCERTAIN / NOT_VISIBLE / unreadable dataset values are `NULL` and never take part; a low-confidence OCR reading is never evidence (INCONCLUSIVE); a missing
match is NOT_AVAILABLE, never a mismatch. Records from the sealed-test split are used for these comparisons (disclosed in the stored explanation and as a short
"includes sealed-test records" marker in the UI) and were not used to tune any rule or threshold.

The Validation UI shows each card as: status, extracted value, reference value, short evidence source, one sentence, plus one compact "Historical dataset" line with its own
status. The Account Number card shows only the status and the two values (its status is the historical comparison). The first sentence of the stored explanation is
displayed; the full text, the source filenames and splits stay in the stored result.
