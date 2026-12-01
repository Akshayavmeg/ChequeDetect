# M6 - Fraud Detection: Architecture Inspection and Design

Status: **IMPLEMENTED (2026-11-28/29) under decisions F-1..F-12 (section 15). All four modules ship DISABLED; none has been evaluated.** Written 2026-11-28 after inspecting M1-M5.

Scope guard: design only. No change to M1-M5, existing migrations, data or files. No synthetic cheque images. No cheque data leaves the local system. No model training without approved data and usage rights. No accuracy claim is made anywhere in this document: **none of the proposed detectors has been built or measured**.

Business or policy items I cannot decide are marked **[F-n]** and collected in section 13.

---

## 1. What the inspection found

### 1.1 Existing fraud-related assets (all unused)
| Asset | State | Consequence |
|---|---|---|
| `fraud_analyses` (V1) | Empty, never mapped by any entity. One row per cheque (`cheque_id UNIQUE`); columns `exact_duplicate_found`, `near_duplicate_image_found`, `tampering_score`, `signature_similarity_score`, `anomaly_score` (NUMERIC 0-1), `findings` JSONB. | The 1:1 shape cannot hold append-only run history, and `*_score` columns invite reading uncalibrated numbers as probabilities. **Proposal: leave it untouched and unused** and add new tables ([F-6]). |
| `risk_scores` (V1) | Empty, unmapped. Has `fraud_score`, `composite_risk_score`, `decision` (APPROVED/MANUAL_REVIEW/REJECTED), `critical_validation_failure`. | Belongs to M8. M6 does not write it. |
| `manual_reviews` (V1) | Empty, unmapped. | Belongs to M9. M6 does not write it. |
| `bank_accounts.reference_signature_path` (V1) | Column exists; **0 of 3 rows have a value**; the table is the legacy US-style one M5 deliberately does not use. | There is **no reference-signature source today**. M5's mock banking data contains none either. |
| AI service | `app/fraud_detection/schemas.py` is an unused M1 draft (single `tamperingScore`, `signatureSimilarityScore`, `anomalyScore` plus findings, `FraudAnalysisContext` with historical amounts). `signature_analysis/` and `image_processing/` are empty packages. No fraud endpoint. | The draft is superseded by this design (section 8.2). |
| Libraries in the AI image | OpenCV 4.10, NumPy 2.3, Pillow 13. **Not present:** scikit-learn, scikit-image, SciPy. | Phase A needs no new dependency. Anything else needs approval ([F-9]). |
| Frontend | `/fraud-analysis` is a placeholder page ("M6-M7"), visible in the sidebar to ADMIN and REVIEWER only. | The page already exists and has the intended audience. |
| Roles | `Role.java`: "REVIEWER works manual review cases and views supporting fraud evidence." | Supports restricting fraud detail to ADMIN and REVIEWER (section 10). |
| Docs | `architecture.md` section 6 and `development-roadmap.md`: M6 = tampering + signature, M7 = anomaly, M8 = composite risk + decision, M9 = review UI. Risk is combined **only** in M8 by the backend. | Your M6 scope is wider than the roadmap (adds duplicate investigation, patterns, explainable summary). Section 2 reconciles this without touching M7/M8. |

### 1.2 Data M6 can read (read-only)
- **OCR** (`ocr_extractions.raw_ocr_payload`): fields with confidence/verification, and **text-region bounding boxes** (the OCR response already carries `regions[{page,bbox}]`). Boxes are the only layout information available without a new detector.
- **M5** (`validation_runs`, `validation_results`, `cheque_field_confirmations`): outcomes, evidence, duplicate references, confirmed account/payee/date, `resolved_bank_code`/`account_ref`/`cheque_number` with the `reliable` flag.
- **Stored file**: bytes from the private upload volume via `FileStorageService.read` (JPEG, PNG or PDF; TIFF is rejected at upload).
- **M5 test uploads and the two lines of M2 test uploads** are real or trivial test files already in the database; see section 14.

### 1.3 Constraints that shape the design
1. **Nothing to calibrate against.** No tampered, forged or fraudulent cheque is labelled anywhere in the project. Every threshold would be an assumption, so outputs must be *ordinal indicators with explanations*, not probabilities.
2. **Forensic traces are fragile.** Uploads are JPEG/PNG/PDF; TIFF scans are converted before upload (as for the IDRBT tests). Re-encoding, rescaling and compression erase or imitate the traces most tampering detectors rely on.
3. **Cheques look alike.** Printed layouts, logos and security backgrounds repeat across every cheque of a bank, so naive "similarity" and "copy-move" detectors will fire on genuine cheques.
4. **Signatures have no reference source** and natural variation is large.
5. **M5 principle carries over:** missing or unreliable input is INCONCLUSIVE, never evidence; modules are independent; the backend owns aggregation; OCR confidence, validation and fraud indicators stay separate.

---

## 2. Scope and how it fits the roadmap

| Your M6 item | Delivered by | Notes |
|---|---|---|
| Image tampering indicators | Module T (section 5.1) | AI service. Indicator-only. |
| Duplicate and near-duplicate investigation | Module D (5.2) | Re-uses M5 findings read-only, adds near-duplicate search and an evidence package. |
| Signature-region anomaly indicators | Module S (5.3) | Locator + quality always; comparison only when an approved reference source exists. |
| Unusual cheque patterns | Module P (5.4) | Backend rules over this system's own reliable data. **Amount-based statistics stay in M7** ([F-4]). |
| Explainable risk scoring and evidence | Evidence register + review-priority band (5.5) | **Not** the M8 composite and **not** a decision. See 5.5 for why "score" is an ordinal band, not a probability. |

M7 (statistical anomaly on amounts/history) and M8 (composite risk and decision) are unchanged. M6 hands M8 a structured `FraudEvidenceSummary` and nothing more.

---

## 3. Architecture

```
React (Fraud Analysis page + evidence viewer; REVIEWER/ADMIN)
   | JWT
Spring Boot  --------------------------------------------------------------------
  FraudController / FraudAnalysisService   (owns runs, persistence, audit, aggregation)
    |-- FraudFactsBuilder     read-only view: OCR payload, M5 latest run + confirmations, stored file bytes
    |-- AI client(s)          per-module calls to FastAPI (internal key, bytes in request, timeouts)
    |-- Module P (patterns)   pure Java rules over this system's data
    |-- Module D (matching)   fingerprint store + candidate search + M5 duplicate import
    |-- FraudEvidenceGuard    per-module tier/strength invariants (same idea as M5's guard)
    '-- EvidenceRegister      tiers, counts, review-priority band, "what was not assessed"
  PostgreSQL: fraud_analysis_runs, fraud_module_results, fraud_findings, image_fingerprints,
              fraud_artifacts, (signature_reference_samples - only if a source is approved)
FastAPI (stateless, CPU, offline, no DB):
  /ai/v1/fraud/integrity   Module T      /ai/v1/fraud/fingerprint + /compare   Module D
  /ai/v1/fraud/signature/locate|quality|compare   Module S
```
- **Non-interference with M1-M5.** M6 adds new packages, tables, endpoints and an AI router. It reads OCR and M5 rows through read-only repository methods. It never calls `OcrService` or `ValidationService`, never writes `cheques.status`, `ocr_extractions`, confirmations or validation rows, and never changes an M5 rule or flag. M5's tests that forbid the word "fraud" apply only to the M5 rule results and are unaffected.
- **Trigger.** Explicit, like OCR and M5: `POST /cheques/{id}/fraud-analysis` (asynchronous, claimed atomically, polled). Requires `OCR_COMPLETED`. M5 validation is **not** required: if no M5 run exists the register says "validation not run" instead of guessing.
- **Independence.** Each module returns its own result; one module's failure, missing input or timeout never changes another's. Aggregation is computed afterwards and never fed back (same discipline as M5).
- **Feature flags.** Every module has `app.fraud.modules.<M>.enabled`, default **false** until its evaluation gate (section 7) is passed or you explicitly accept it as "experimental indicator". Disabled = `NOT_ASSESSED`, shown as such.

---

## 4. Evidence tiers (the core vocabulary)

| Tier | Meaning | Examples | May it raise concern alone? |
|---|---|---|---|
| **VERIFIED_FINDING** | A *fact about the data*, deterministic and reproducible, no interpretation. It says what is true, **not** that fraud occurred. | Two uploads are byte-identical (M5, SHA-256). The same bank+account+cheque number exists on another cheque. A PDF contains more than one revision. An image carries an editing-software tag. | It states a fact; any inference from it needs a person. |
| **SUSPICIOUS_INDICATOR** | A heuristic signal that something differs from what is expected, with an **ordinal strength** (WEAK / MODERATE / STRONG, uncalibrated) and a plain-language explanation and region. | A noise-level discontinuity around a field; a near-duplicate of another cheque with different handwritten fields; a signature region that differs from the reference set beyond its own variation. | **No.** Never proof. A signature difference or an image anomaly alone is only an indicator. |
| **INCONCLUSIVE** | The module could not assess: missing reference, poor image quality, unsupported format, disabled module, timeout. | No reference signature; image below minimum resolution; PDF with only vector text. | Never evidence either way. |
| `NOT_ASSESSED` / `ERROR` | Module disabled / technical failure. | | Shown as "could not be evaluated". |

Rules enforced by the evidence guard (tests assert them):
1. **Only deterministic facts may be VERIFIED_FINDING.** A heuristic detector can never produce one.
2. **Strength is ordinal and per indicator.** No module emits a probability, percentage or "accuracy". Raw similarity numbers may be shown only labelled "uncalibrated measure".
3. **A single indicator is never described as fraud.** No code, text or field uses "fraud detected", "forged", "tampered" as a conclusion; wording is "indicator", "differs", "inconsistent with".
4. **Poor input yields INCONCLUSIVE, not a weaker indicator.** A signature compared on an unusable crop is INCONCLUSIVE.
5. **Indicators need a stated reference.** "Differs from X" must name X (the reference set, the rest of the image, the other cheque).
6. **OCR confidence, M5 outcomes and fraud indicators are shown side by side and never merged into one number.**

---

## 5. Modules

### 5.1 Module T - image integrity and tampering indicators (AI service, OpenCV/NumPy/Pillow)
| | |
|---|---|
| Inputs | Stored file bytes; OCR text-region boxes (optional, used to focus field regions); page image(s). |
| Phase A checks (no new dependency) | **(a) File structure facts** (VERIFIED_FINDING): PDF revision count / incremental updates, producer string, number of embedded images; JPEG quantisation-table family and EXIF `Software`; PNG ancillary chunks. These are *facts*, not conclusions. **(b) Block-noise consistency:** high-pass residual variance per block; report connected blocks that are outliers versus the whole page and versus the page's own printed regions (SUSPICIOUS_INDICATOR). **(c) Ink consistency inside handwritten regions:** colour/stroke statistics of OCR regions within one field versus the rest of that cheque's handwriting. **(d) Resampling signature:** periodic correlation in the residual spectrum for regions that look rescaled. **(e) Copy-move:** local-feature self-matching with geometric verification, with **masking of the repeated printed template** (logos, guilloche) to limit false positives. |
| Deferred (needs approval) | JPEG double-compression and ELA (JPEG inputs only; weak and format-dependent); learned splicing detectors (require pretrained weights with a checked licence and evaluation data). |
| Outputs | Findings with tier, strength, region boxes (page coordinates), explanation, and a `limitations` list. Optional overlay artifact (derived image, stored privately). |
| INCONCLUSIVE when | Resolution below a configured minimum, heavy compression, vector-only PDF, grayscale conversions that destroyed colour cues, image too small for block statistics. |
| Known limits (stated in UI) | Scanner/PNG/JPEG re-encoding erases traces; printed security patterns trigger copy-move and noise detectors; a clean result is not evidence of authenticity. |
| Evaluation gate | Section 7.1. Until passed, module T ships **disabled**, or enabled as "experimental" with every indicator capped at WEAK. |

### 5.2 Module D - duplicate and near-duplicate investigation (backend + AI service)
| | |
|---|---|
| Inputs | M5 DUPLICATE result and references (read-only); stored file; fingerprints of previously analysed cheques. |
| Verified facts (imported, not recomputed) | Exact file duplicate; duplicate cheque reference. Shown with M5's references. M6 adds a **VERIFIED_FINDING** only when it can re-check the fact deterministically (e.g. SHA-256 equality). |
| New: near-duplicate candidates | AI service `fingerprint` returns a perceptual hash (pHash/dHash, 64-bit) and a coarse layout signature. Backend stores them (derived, not reversible to the image) and finds candidates by Hamming distance in SQL. |
| New: pair verification | AI service `compare(a, b)` aligns the two images (feature matching + RANSAC), masks the shared printed template, and reports **which variable regions differ** (handwriting/field areas) and by how much. |
| Classification | `RESCAN_OF_SAME_IMAGE` (SUSPICIOUS_INDICATOR, MODERATE: same content re-presented); `SAME_FORM_DIFFERENT_CONTENT` (INFO/WEAK: same template, different writing - **expected for genuine cheques of one bank, never an indicator by itself**); `SAME_CHEQUE_REFERENCE_DIFFERENT_FIELDS` (the M5 reference match plus differing variable regions: SUSPICIOUS_INDICATOR, STRONG - an altered re-presentation pattern, still not proof). |
| INCONCLUSIVE when | Fingerprint not yet computed for the candidate, low resolution, alignment fails. |
| Evidence package | Pair reference, aligned overlay with differing-field boxes, side-by-side view served by an authenticated endpoint (no public file access). |
| Key risk | Whole-image hashes of two genuine cheques from the same bank are close. Thresholds **must** be taken from the measured distribution on real data (section 7.2), not assumed. |

### 5.3 Module S - signature-region anomaly indicators (AI service)
| Step | Notes |
|---|---|
| 1 Locate | Signature region from layout cues (lower-right area, ink density, exclusion of OCR text boxes and printed lines). A learned locator needs labelled boxes (IDRBT has 112 `sign` boxes, usage to be confirmed). Locator output carries its own confidence and may be INCONCLUSIVE. |
| 2 Quality | Ink amount, blur, overlap with stamps/lines, crop size. Poor quality -> INCONCLUSIVE. This step ships even if comparison does not. |
| 3 Reference | **A reference source is required and does not exist.** Candidates: specimen signature cards from MassMutual's core banking (needs approval, format and consent), or earlier cheques in this system **only as a weak "differs from earlier cheques in this system" signal** (those are not verified genuine). No synthetic signature images will be created. [F-2] |
| 4 Compare (Phase A, classical, explainable) | Aligned structural similarity and simple stroke features (extent, slant, stroke width, ink density, component count) compared to the reference set's **own variation**: an indicator is raised only when the new sample falls outside what the reference samples vary by, and only with at least N references (N configured, default 3). |
| Phase B (needs approval) | A pretrained or trained signature-verification network. Requires licensed weights and an approved evaluation set; no training without approved data and usage rights. |
| Outputs | `SUSPICIOUS_INDICATOR` (WEAK/MODERATE) "signature region differs from the reference set", reference-set size, quality flags, crop box. Never VERIFIED; never STRONG from Phase A alone; **never reported as a mismatch verdict**. |
| Limits | Natural variation, different pens, scan quality, stamps over signatures, multiple signatories, joint accounts. |

### 5.4 Module P - unusual cheque patterns (backend, rules)
Computed only from **reliable/confirmed** data in this system (M5 `resolved_*` fields with `reliable=true`, confirmed account/payee/date, upload metadata). Amount is not a confirmed field, so amount-based patterns are **out of M6** ([F-4]).
| Pattern (examples) | Needs | Notes |
|---|---|---|
| Cheque-number sequence anomalies for a confirmed account (reuse, large jump, out-of-order burst) | confirmed account, reliable number | Facts (reuse) vs indicators (jump). |
| Burst: many cheques for one account or payee in a short window | confirmed account/payee, upload time | Window and count are configuration assumptions. |
| Same confirmed payee repeated across accounts | confirmed payee | Indicator only; common for legitimate businesses. |
| Date patterns: identical dates in bulk, date far from upload time | confirmed date | Overlaps M5 expiry only partly. |
| Upload-origin patterns: many cheques from one uploader/IP | audit data | **Sensitive (insider angle); needs a governance decision** [F-8]. |
Every pattern is a SUSPICIOUS_INDICATOR (WEAK/MODERATE) or INCONCLUSIVE with its rule, count, window and the matching record ids. "Unusual" is explicitly not "fraudulent"; there are no base rates yet.

### 5.5 Evidence register and review-priority band (backend)
- **Register:** all findings grouped by tier and module, each with evidence, region, reference ids, limitations; plus the list of modules **not assessed** and why; plus a side-by-side panel for OCR confidence and the M5 summary (read-only).
- **Review priority band** (`NONE_RAISED`, `ELEVATED`, `HIGH`) computed by transparent, configurable rules, **not a probability**:
  - every contribution is listed (e.g. "WEAK noise indicator +1, MODERATE near-duplicate +2");
  - `ELEVATED` needs at least one SUSPICIOUS_INDICATOR of MODERATE or higher;
  - `HIGH` needs **independent** support: indicators from at least two different modules, or one STRONG indicator plus a VERIFIED_FINDING from another module;
  - **a single signature indicator or a single image-anomaly indicator can never exceed `ELEVATED`**, whatever its strength;
  - INCONCLUSIVE and NOT_ASSESSED never lower or raise the band; they are displayed;
  - all weights and thresholds are configuration assumptions (like M5's date policy), flagged `policy-confirmed: false`, and the band never produces `criticalFailure`-style hard gates.
- The band is a **triage aid for a human**. The system contains no approve/reject for M6, no auto-escalation, no customer-facing consequence. M8 may combine the structured summary later under its own rules.
- Why not a numeric fraud score: with no labelled data, any number would imply a calibration that does not exist. If you later approve labelled data, calibrated scores can be introduced and *evaluated* then.

---

## 6. Integration without modifying OCR or M5

| Need | How, read-only |
|---|---|
| Page layout / field boxes | Parse `ocr_extractions.raw_ocr_payload.regions` (new reader class; the payload is never rewritten). |
| Which account/number to compare | M5 `resolved_account_ref`, `resolved_cheque_number`, `resolved_bank_code`, `reliable` flag and the confirmed fields. |
| Duplicate facts | M5 `DUPLICATE` result and `references`. |
| Reliability of the cheque number | M5's existing reliability flag logic is re-read from the stored run, not re-implemented differently. |
| Run linkage | `fraud_analysis_runs.m5_run_id` records which M5 run was read (nullable). |
| Staleness | Same pattern as M5: a fraud run records the OCR `processed_at` and M5 run id it used; the UI shows "inputs changed" when they differ. |
The new reader classes live in the new `fraud` package. No M1-M5 source file needs editing except additive registration (an AI-client bean, router include), to be itemised at implementation time.

---

## 7. Data and evaluation strategy (no training, no claims)

**What exists:** the 112 real IDRBT originals (read-only, outside OneDrive) with field boxes (including `sign`), bank and cheque-number ground truth, writer metadata. They contain **no tampering, forgery or duplicate labels**. Whether IDRBT's terms permit signature or forensic experiments must be confirmed by you [F-1].

### 7.1 Module T - tampering indicators
| Need | Candidate source | Status |
|---|---|---|
| Real altered cheques with confirmed alterations and labelled regions | MassMutual-held cases (legal/privacy approval, de-identification) | **Unknown/unavailable** |
| Authentic cheques physically altered under controlled, consented conditions, then scanned | A small red-team exercise with real blank cheque forms (not synthetic images) | Needs your approval |
| Method sanity on generic image forgery | Public image-forensics datasets (for example CASIA, Columbia, CoMoFoD families) | **Not verified: licence, availability and suitability unchecked; non-cheque domain** |
| False-positive rate on genuine cheques | The real IDRBT originals plus MassMutual genuine cheques | Available (IDRBT); production genuine set needs approval |
Metrics to define with you before measuring: indicator rate on genuine cheques (review burden), detection at a fixed review-burden budget, localisation overlap with labelled regions, per-bank breakdown. **Acceptance thresholds are yours to set.**

### 7.2 Module D - duplicates and near-duplicates
| Need | Source | Status |
|---|---|---|
| Distribution of whole-image distances between genuine, *different* cheques (the false-positive baseline) | IDRBT 112 originals (6,216 pairs), per bank | Available now (read-only analysis, no new data) |
| Positive pairs: the same cheque re-scanned, re-compressed, cropped, rotated | Physical re-scans of real cheques (approval), or **derived variants of real images** (re-encode, rescale, rotate) | **[F-3] decision needed: derived variants of real cheques are not synthetic cheques, but they are generated images; I will not create any without your approval.** |
| Altered re-presentation pairs (same cheque, changed field) | Red-team exercise (as 7.1) | Needs approval |
Exact-duplicate and cheque-reference checks are already deterministic (M5) and need no evaluation beyond tests.

### 7.3 Module S - signature indicators
| Need | Source | Status |
|---|---|---|
| Reference signatures per account | Core-banking specimen signatures | **None available** [F-2] |
| Genuine-vs-genuine and genuine-vs-other-writer pairs | IDRBT `sign` boxes with writer identity (each cheque was filled by two volunteers; **which volunteer signed is not established** and would need an audit like the M3.6 one) | Needs verification |
| Skilled forgeries | None in the project; public signature-verification sets exist (for example CEDAR, GPDS, MCYT, BHSig260) | **Not verified: licences, scripts and background conditions differ from cheques** |
Different-writer pairs measure "random forgery" separation at best; they say nothing about skilled forgeries. That limitation will be printed beside any result.

### 7.4 Module P - patterns
No labelled history exists. Evaluation = (a) rule correctness tests; (b) on real operational data, the **flag rate** and a human-adjudicated sample of flags (precision estimated with its uncertainty), run only after you approve using production data and a reviewer protocol.

### 7.5 Evidence register and band
Evaluated as a human-factors question, not accuracy: do reviewers understand the reasons, agree with the ordering on a labelled sample they create, and does the band reduce or increase review time. Requires a reviewer study you approve.

### 7.6 Ground rules for any evaluation
Split by writer/account/bank, never by image; hold-out sealed before threshold choice (the M3.7-2 freeze-then-test-once discipline applies); report counts with confidence intervals; no result reported as "accuracy" or "detection rate" without labelled data and a stated denominator; negative results are published too.

---

## 8. Database and API proposal (additive; nothing is created now)

### 8.1 Migration V8 (all environments; V1-V7 untouched)
```
fraud_analysis_runs   id, cheque_id FK, run_number, status (COMPLETED|FAILED|RUNNING), requested_by FK users,
                      started_at, completed_at, rules_version, ai_service_version, config_hash,
                      ocr_processed_at, m5_run_id (nullable FK validation_runs),
                      review_priority (NONE_RAISED|ELEVATED|HIGH), priority_contributions JSONB, modules_not_assessed JSONB
                      UNIQUE (cheque_id, run_number)
fraud_module_results  run_id FK, module (TAMPERING|DUPLICATE|SIGNATURE|PATTERNS), status (COMPLETED|INCONCLUSIVE|NOT_ASSESSED|ERROR),
                      duration_ms, module_version, limitations JSONB      UNIQUE (run_id, module)
fraud_findings        id, run_id FK, module, tier (VERIFIED_FINDING|SUSPICIOUS_INDICATOR|INCONCLUSIVE), code, strength (WEAK|MODERATE|STRONG|NULL),
                      evidence JSONB, regions JSONB, refs JSONB, detail JSONB (no cheque text, no account numbers, no names)
image_fingerprints    cheque_id FK UNIQUE, phash BIGINT, dhash BIGINT, layout_sig, algorithm_version, computed_at
fraud_artifacts       id, run_id FK, finding_id FK nullable, kind (OVERLAY|DIFF|CROP), storage_path (private volume), sha256, created_at, expires_at
signature_reference_samples   (ONLY if a source is approved, F-2) account_ref, storage_path, sha256, source_system, collected_on,
                      usage_basis, status, created_by
```
CHECK constraints on enums, FK integrity, and a Postgres constraint script (like M5's) are part of the plan. Legacy `fraud_analyses`, `risk_scores`, `manual_reviews` stay untouched.

### 8.2 AI service (stateless, internal key, offline)
`POST /ai/v1/fraud/integrity` (file, optional boxes) -> module T result. `POST /ai/v1/fraud/fingerprint` (file) -> hashes. `POST /ai/v1/fraud/compare` (two files) -> pair verification. `POST /ai/v1/fraud/signature/locate|quality|compare`. Per-module endpoints (not one `analyze`) so modules stay independent, time-boxed and individually disable-able. The M1 draft `FraudAnalysisResponse` (single scores) is superseded and will be replaced, with `docs/api-design.md` updated. Responses never carry an approve/reject field or a probability.

### 8.3 Backend (JWT)
| Method | Path | Roles (proposal [F-5]) | Purpose |
|---|---|---|---|
| POST | `/api/v1/cheques/{id}/fraud-analysis` | ADMIN, REVIEWER | Start (202, async, atomic claim, 409 if running). Needs `OCR_COMPLETED`. |
| GET | `/api/v1/cheques/{id}/fraud-analysis` | ADMIN, REVIEWER | Latest run with tiers, findings, band, not-assessed list, `stale`. |
| GET | `/api/v1/cheques/{id}/fraud-analysis/history` | ADMIN, REVIEWER | All runs. |
| GET | `/api/v1/fraud-artifacts/{id}` | ADMIN, REVIEWER | Authenticated overlay/diff image (no public file access; each view audited). |
| GET | `/api/v1/cheques/{id}/similar` | ADMIN, REVIEWER | Near-duplicate candidates and pair evidence. |
| (later, only if F-2 approved) | `/api/v1/accounts/{ref}/signature-references` | ADMIN | Manage reference samples. |
Operators see only a neutral "referred for review" flag, not indicator detail (see 10, tipping-off).

### 8.4 Frontend
Replace the `/fraud-analysis` placeholder with a cheque-centred evidence view: tier columns, per-module status, overlays on the cheque image (blob fetch with the JWT), the "not assessed" list, the OCR confidence and M5 panel side by side, and the standing note *"Indicators are not proof of fraud and are not a decision."* No red/green verdict styling.

---

## 9. Implementation sequence (after approval; each step gated and green before the next)
0. Approvals and data decisions in section 13.
1. V8 schema + Postgres constraint script; evidence model, tiers, `FraudEvidenceGuard`, run orchestration with **stub modules**; tests (tier invariants, independence, aggregation, privacy).
2. Module D: M5 import and evidence package; fingerprint store; **measure the IDRBT distance distribution first** (read-only), then choose thresholds; pair verification.
3. Module P (non-amount rules) with tests.
4. Module T Phase A: structure facts first, then pixel indicators behind the module flag; evaluation gate before enabling.
5. Module S: locator + quality only; comparison only if F-2 is approved.
6. Evidence register + band; frontend view; Docker end-to-end on real uploads (no synthetic images); M1-M5 regression.
7. Report; stop for approval.

---

## 10. Security and privacy
- **Local only.** No cheque image, derived feature, hash or signature leaves the machine; the AI service stays on the internal network; model weights (if any) are pre-approved, checksummed and baked in; no runtime downloads (offline flags stay on).
- **Sensitive derived data.** Fingerprints and signature features are derived personal data; signature samples are especially sensitive (biometric-like). Private volume, role-restricted access, audit on every view, retention period to be set [F-7]; at-rest encryption decision aligned with M5's Q-9.
- **No leakage via logs or errors.** Logs carry ids, module names, codes, durations. Never regions' text, field values, similarity features or file names. Same assertions as M4/M5 tests.
- **Tipping-off and fairness.** Fraud indicators are visible only to ADMIN and REVIEWER; operators see a neutral status. Findings never go to the customer or trigger any automatic action. UI wording prevents automation bias (no scores, no verdict colours, limitations always visible).
- **Evidence integrity.** Runs are append-only; each finding stores module version, config hash and inputs' ids so an indicator can be reproduced and challenged.
- **Abuse and resource safety.** Size/pixel limits, per-module timeouts, one analysis at a time (CPU), bounded candidate search, no user-controlled paths.
- **Legal/regulatory.** Retention and use of fraud indicators, record-keeping and any regulator reporting duties need MassMutual compliance input; the system makes no legal determination.
- **No synthetic cheque images; no external AI services; no training** without approved data and rights.

---

## 11. Test plan (summary)
Unit tests per module and per tier rule; per-module independence and aggregation tests (as M5); invariants (no probability field, VERIFIED only for deterministic facts, a single signature or image indicator never exceeds ELEVATED, INCONCLUSIVE never changes the band, no "fraud/forged/tampered" conclusion wording); privacy tests (logs, audit, responses); role tests (OPERATOR sees no detail); Postgres constraint script and `ddl-auto: validate` start-up; end-to-end on real uploads only; full M1-M5 regression. **Algorithm unit tests need images:** I propose generic non-cheque numeric arrays (gradients, noise, rectangles) for pixel-level unit tests, with no cheque-like synthetic images [F-3].

---

## 12. Dependencies and risks
| Item | Detail |
|---|---|
| New dependencies | Phase A: none (OpenCV, NumPy, Pillow). Optional with approval: a PDF structure library (for revisions), SciPy/scikit-image (spectral/structural measures), pretrained signature or forensic models (licence + data checks). |
| Compute | Pixel analysis of 2400x1100 pages is seconds-scale on the 2-CPU limit; copy-move and pair alignment are heavier. Per-module budgets and one-at-a-time execution. |
| False positives | Highest risk: printed templates, scan artefacts, natural handwriting variation. Mitigated by template masking, "own-variation" baselines, ordinal strengths, flags default-off. |
| Forensic trace loss | Upload format conversion erases traces; clean results mean little. Stated in the UI. |
| No labelled data | Cannot calibrate or claim performance; modules ship as indicators. |
| Reference signatures | No source; Module S comparison cannot start without it. |
| Over-reliance | Reviewers may treat indicators as verdicts. Mitigated by wording, no scores, mandatory limitation display, and the reviewer study. |
| Privacy/legal | Signature and fingerprint data; retention; insider-pattern analysis (F-8). |
| Scope creep | Pressure to add decisions or amount statistics; kept to M7/M8. |
| H2 vs PostgreSQL | M5 showed column-type differences only PostgreSQL catches; the Postgres check is mandatory again. |

---

## 13. Decisions needed from you
| ID | Question | My default if unanswered |
|---|---|---|
| F-1 | May the IDRBT originals be used for fraud-module experiments (distance distributions, signature crops, `sign` boxes)? Any usage restrictions? | Distance distribution on IDRBT only (read-only, no copies), nothing else. |
| F-2 | **Reference signature source** (specimen cards from core banking?) and consent/usage basis. | Module S ships locator + quality only; no comparison. |
| F-3 | May I create derived variants of **real** cheque images (re-encode/rescale/rotate) for near-duplicate tests, and use generic non-cheque arrays for pixel unit tests? | No derived cheque images; generic arrays for unit tests only. |
| F-4 | Add confirmed **amount** (and which statistics belong to M6 vs M7)? Needs an approved change to M5's confirmation fields. | Amount-based patterns stay in M7. |
| F-5 | Who may run and view fraud analysis? | ADMIN and REVIEWER run and view; OPERATOR sees a neutral "referred" flag only. |
| F-6 | Leave legacy V1 `fraud_analyses` unused and use new tables? | Yes. |
| F-7 | Retention for fingerprints, overlays and signature samples; encryption at rest. | 90-day artifacts, fingerprints kept with the cheque, to be confirmed by compliance. |
| F-8 | Allow uploader/IP pattern analysis (insider angle)? | Off; needs a governance decision. |
| F-9 | New dependencies (PDF structure library, SciPy/scikit-image) and any pretrained models. | Phase A with no new dependency. |
| F-10 | Any red-team/physical-alteration exercise, real fraud-case data or reviewer study to build evaluation sets. | None until approved. |
| F-11 | Are "review-priority bands" acceptable in M6, with the numeric composite left to M8? | Yes. |
| F-12 | Per-module feature flags default off until evaluated. | Yes. |

---

## 14. Existing test uploads (reported, not touched)
**The two M5 test uploads** (both are the *same* real IDRBT-derived file, so their SHA-256 matches; M5's exact-file duplicate check was exercised with them):
| Cheque id | `original_filename` | Stored file (private volume, server-generated name) | Type / size | Uploaded (UTC) | By | Status | M5 footprint |
|---|---|---|---|---|---|---|---|
| `f6febb01-fcac-48e0-9412-453a0e8f38ae` | `scan.png` | `2026/11/bb9af6a3-fb8e-4e88-abe8-043df92bccc2.png` | image/png, 5,330,572 B | 2026-11-28 13:33:47 | operator.demo | OCR_COMPLETED | 1 validation run, 2 confirmations |
| `20da8116-143f-4889-93cb-aef5254a107a` | `scan.png` | `2026/11/a5121cc1-7250-47dc-8ae0-6fd127f6ed71.png` | image/png, 5,330,572 B | 2026-11-28 13:37:38 | operator.demo | OCR_COMPLETED | 2 validation runs, 3 confirmations |
SHA-256 prefix of both: `52ce5ff2c38d`. The client filename is the generic `scan.png` used by my test script; the original IDRBT filename is not stored. No cheque content is shown here.

**The other six rows** are the M2-era upload checks from 2026-11-27 (`ok.jpg`, `ok.png`, `ok.pdf`, two batches; ids `d568ed5b-...`, `508069d5-...`, `bb661d71-...`, `54caa393-...`, `ea9e6ada-...`, `216e34fb-...`).
Nothing was deleted or modified. `fraud_analyses`, `risk_scores`, `manual_reviews` each contain 0 rows.

---

## 15. Approved decisions and implementation map (2026-11-28)
Status: design approved with the decisions below. Implementation follows. Each row names the code and the test that proves it.

| Decision | Implementation | Test that proves it |
|---|---|---|
| **F-1** no IDRBT use for M6 | No M6 code, test or script reads `ocr-poc/`, `datasets/idrbt` or any IDRBT-derived file. The two existing M5 test uploads (IDRBT-derived) are never analysed: the real-stack check runs with all modules disabled. | Repository scan test: no fraud source/test file references IDRBT paths; real-stack run shows `NOT_ASSESSED` for every module. |
| **F-2** signature: locate + quality only | `/ai/v1/fraud/signature/assess` returns region and quality only. There is no compare function, no reference table, no reference storage. Backend records an `INCONCLUSIVE SIGNATURE_COMPARISON_NOT_PERFORMED` finding, never an indicator. | AI test: response has no similarity field; backend test: module S can never emit a `SUSPICIOUS_INDICATOR`; migration check: no signature table. |
| **F-3** no derived/synthetic cheque images | Pixel tests use generic numeric arrays only (noise fields, flat arrays, simple rectangles/strokes). Metadata-fact tests use tiny generic files built in memory (a PNG with a text chunk, a JPEG with an EXIF tag, a minimal PDF). No cheque image is read, copied, altered or re-encoded. | Review of test sources; no test reads from disk images. |
| **F-4** amount patterns stay in M7 | Module P has no amount input. M5 confirmation fields and rules are untouched. | Test: no pattern reads amount fields; M5 suite unchanged. |
| **F-5** access control in the backend | `@PreAuthorize` on every fraud endpoint: run/detail/history/image = ADMIN, REVIEWER; `GET .../fraud-referral` (neutral status only) = any authenticated role. The UI also hides detail but is not relied on. | Integration tests: OPERATOR gets 403 on every detail endpoint and sees only `NOT_ANALYSED/ANALYSED/REFERRED_FOR_REVIEW`; anonymous 401. |
| **F-6** new tables, V8 only | `database/migrations/V8__fraud_analysis.sql`: `fraud_analysis_runs`, `fraud_module_results`, `fraud_findings` (append-only runs). V1-V7 untouched; legacy `fraud_analyses`, `risk_scores`, `manual_reviews` untouched and unused. | PostgreSQL constraint script; Flyway on the real database; Hibernate validation; no code references the legacy tables. |
| **F-7** retention/encryption | **No derived images are stored**: overlays are drawn in the browser from region boxes over the original image, so there are no overlay artifacts to retain, and no `fraud_artifacts` table. No fingerprints are computed (near-duplicate is disabled), so no fingerprint table. No signature storage. Run/finding rows `ON DELETE CASCADE` from the source cheque. 90-day artifact retention and mandatory encryption at rest are documented as requiring MassMutual compliance confirmation; the development environment does **not** encrypt at rest (plaintext Postgres volume). | Constraint script proves the cascade; docs section 16 states the dev gap. |
| **F-8** no uploader/IP patterns | Module P has no uploader or IP input and findings never contain them. | Test: pattern queries and findings contain no uploader/IP data. |
| **F-9** no new dependencies | AI code uses only OpenCV, NumPy, Pillow (and the standard library for PDF/PNG/JPEG byte parsing). No `requirements.txt`/`pom.xml` change; no model downloads. | Diff check of dependency files. |
| **F-10** no data, training or accuracy claims | No training code. No result is described as accuracy, detection rate, probability or calibrated score; strengths are ordinal and labelled uncalibrated. | Guard test: no numeric probability/score field in any API or schema; wording test. |
| **F-11** priority bands | `NONE_RAISED`, `ELEVATED`, `HIGH` as investigation-priority labels. A single image-integrity or signature indicator never exceeds `ELEVATED`; `HIGH` needs independent support from two modules. No decision, no automatic action. | Band unit tests (including the single-indicator cap) and API contract test (no decision/approve/reject/fraud-score fields). |
| **F-12** flags default false | `app.fraud.modules.{TAMPERING,DUPLICATE,SIGNATURE,PATTERNS}: false` in every shipped configuration. Disabled = `NOT_ASSESSED`. | Shipped-configuration test reads the real YAML files and asserts all four are false. |
| **Near-duplicate** disabled | Module D imports and displays M5's deterministic duplicate results read-only and always records a `NEAR_DUPLICATE_NOT_ASSESSED` limitation. No fingerprint code, no thresholds. | Test: module D never emits a near-duplicate indicator; no fingerprint endpoint exists. |

### Scope adaptations I am making inside the approval
- **Module T** ships (all disabled by default): (a) deterministic file-structure facts (editing-software tags, PDF revisions) and (b) one experimental pixel check, block-noise consistency, with strength **capped at WEAK** and an explicit "uncalibrated, unevaluated" label. Copy-move, ink-consistency and resampling checks are **deferred**: they need cheque data to tune and to limit false positives.
- **Module P** has three non-amount patterns (account burst, payee reuse across accounts, date cluster) with thresholds that are configuration assumptions, no base rates, indicators only.
- **Evidence view** needs the original image: a new authenticated, audited `GET /api/v1/cheques/{id}/image` (ADMIN, REVIEWER). This is a new exposure that M2 deliberately lacked; it is restricted, audited, `no-store`, and never public.
- With the approved caps, **`HIGH` is not reachable in M6's shipped modules** (T is capped at WEAK, S emits no indicators). The band logic and its tests still cover it so M7+ can use it.

---

## 16. Implementation notes (what was built, and what was deliberately not)
- **Built:** V8 (`fraud_analysis_runs`, `fraud_module_results`, `fraud_findings`); `fraud` package (evidence model, `FraudEvidenceGuard`, `PriorityCalculator`, `FraudEngine`, `FraudAnalysisService`, read-only `FraudData`); modules D (M5 import only), P (three non-amount patterns), T (structure facts + one experimental pixel check, strength capped at WEAK), S (locate + quality only); AI endpoints `/ai/v1/fraud/integrity` and `/ai/v1/fraud/signature/assess`; backend endpoints (run, latest, history, neutral referral, authenticated image); Fraud Analysis page, evidence panel, operator referral line.
- **Not built (by decision):** near-duplicate detection and fingerprints, any signature comparison or reference storage, uploader/IP patterns, amount patterns, perceptual hashes, derived-image artifacts, new dependencies, model downloads, training.
- **No derived images are stored.** Region overlays are drawn in the browser over the original image, so no `fraud_artifacts` table exists and the 90-day artifact retention is moot in this release.
- **No fingerprint table exists**, so the rule "fingerprints are deleted with their cheque" has nothing to apply to. All M6 rows are `ON DELETE CASCADE` from the cheque.
- **New exposure:** `GET /api/v1/cheques/{id}/image` serves the original upload to ADMIN and REVIEWER only, authenticated, `no-store`, `nosniff`, `Content-Security-Policy: sandbox`, every view audited. M2 had deliberately no image endpoint.
- **Encryption at rest is NOT provided by the development environment** (plaintext PostgreSQL volume and upload volume). It is mandatory before production use and, with the retention periods, requires MassMutual compliance confirmation [F-7].
- **HIGH is not reachable with the shipped modules** (image indicators are capped at WEAK; the signature module emits no indicators; pattern indicators alone are one module). The band logic and tests still cover it.
- **Evaluation status:** no module has been evaluated against labelled data; thresholds are assumptions; nothing here claims accuracy. Enabling any module requires evaluation evidence and explicit approval (F-12).
- Reason texts avoid the words the guard rejects (for example "approve"), which is why they read `NO_EVALUATION_DATA_AVAILABLE` and `NO_REFERENCE_SOURCE_AVAILABLE`.
