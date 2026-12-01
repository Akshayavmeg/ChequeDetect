# M8 design: Risk Scoring and Decision Engine

Status: **IMPLEMENTED 2026-11-30 as a disabled, conservative first version (see section 16). B-1 to B-5 were APPROVED at their proposed defaults on 2026-11-30 (section 12 and section 17). Where the text below describes a per-rule rejection mapping or a mandatory completed fraud module, section 17 supersedes it. B-6, B-8, B-9 (reason and reviewer ID), B-11 (keep disabled) and B-12 were recorded as project-owner defaults on 2026-11-30 (section 18); they are not formal MassMutual approvals. B-7, B-10, B-13, B-14, B-15, the B-9 second approval and the B-11 evidence standard remain unresolved.**
Written after inspecting M5 (`docs/M5-VALIDATION-ENGINE-DESIGN.md`, `validation/`), M6 (`docs/M6-FRAUD-DETECTION-DESIGN.md`, `fraud/`), M7 (`docs/M7-ANOMALY-DETECTORS.md`, `anomaly/`), migrations V1, V6, V8, V9, V10, `application.yml`, the controllers and the roadmap/architecture/API documents.
Items marked **[B-n]** are business-policy decisions MassMutual must approve. Every number in this document marked "PROPOSED" is a placeholder for discussion, **not an approved threshold**.

## 1. Summary of the proposal
M8 is a **deterministic, rules-based decision-support layer** that reads the stored M5, M6 and M7 outputs and produces, for one cheque, a reproducible **recommendation** (`APPROVE`, `MANUAL_REVIEW`, `REJECT`), a **risk category**, and a list of **explainable reasons** with evidence references. It does **not** produce a fraud probability, and the main design choice is to **not** build the weighted numeric composite score that the original roadmap sketched (section 3). A human remains the decision maker: M8 recommends and routes; it takes no customer-facing action by itself in this milestone **[B-1]**.

Three properties follow directly from the approved M5/M6/M7 constraints and from your instructions:
1. **Fail safe, never fail open.** Missing, stale, errored or unassessed evidence can only push a cheque toward `MANUAL_REVIEW`, never toward `APPROVE`.
2. **One weak indicator never decides.** Indicators (WEAK/MODERATE, uncalibrated) can raise review priority; only deterministic facts under a MassMutual-confirmed policy can produce `REJECT`.
3. **OCR confidence is data quality, not risk.** It is displayed and used only to decide whether a human must verify a field.

**Important consequence of the shipped configuration (updated after the B-1 to B-5 approval):** the engine ships disabled, `app.decision.approval-policy-confirmed` is `false`, all five M6/M7 module flags and all four M5 `policy-confirmed` flags ship `false`. With the approved B-4 default a completed fraud module is NOT mandatory, so once the engine and the approval policy are switched on (not done), a cheque with fresh validation, all four operator confirmations and nothing raised could be recommended `APPROVE` ("No concern identified under the configured checks") even while every fraud module is off. With the shipped settings every cheque is still recommended for MANUAL_REVIEW. No cheque can ever be recommended `REJECT` (B-3, B-5).

## 2. What was inspected (inputs M8 can consume)

### 2.1 M5 Validation Engine (backend `validation/`, tables from V6, V9)
| Item | Facts |
|---|---|
| Rules | `CHEQUE_SERIES, ACCOUNT_STATUS, CHEQUE_DATE, PAYEE_MATCH, DUPLICATE, IFSC_BANK` |
| Outcome per rule | `PASS, FAIL, INCONCLUSIVE, NOT_APPLICABLE, ERROR`; severity `INFO, WARNING, CRITICAL`; flag `manual_review`; reason `codes` (e.g. `ACCOUNT_CLOSED`, `ACCOUNT_FROZEN`, `CHEQUE_EXPIRED`, `CHEQUE_FUTURE_DATED`, `DUPLICATE_FILE_SHA256`, `DUPLICATE_CHEQUE_REFERENCE`, `PAYEE_MISMATCH`, `PAYEE_PARTIAL_MATCH`, `IFSC_BANK_CODE_MISMATCH`, `*_NOT_CONFIRMED`, `*_MARKED_UNREADABLE`, `BANKING_DATA_UNAVAILABLE`), evidence (input, source, role, ocr confidence, reliability flag), policy, refs |
| Run summary | `validation_runs`: `overall` (`ALL_PASSED, PASSED_WITH_WARNINGS, NEEDS_REVIEW, HAS_CRITICAL_FAILURE`), `critical_failure`, `manual_review_required`, `banking_source`, `rules_version`, `date_policy_*`, `ocr_processed_at`, `inputs_snapshot`; append-only (`run_number`) |
| Confirmations | `cheque_field_confirmations` (ACCOUNT_NUMBER, PAYEE_NAME, CHEQUE_DATE, EXPECTED_PAYEE; V9 adds AMOUNT): status `CONFIRMED_AS_READ, CORRECTED, MARKED_UNREADABLE`, versions, original OCR value/confidence preserved |
| Critical gate | `critical_failure` is true only for FAIL + CRITICAL; CRITICAL needs `app.validation.policy-confirmed.<RULE>`; **all ship `false`**, and the date policy is a labelled development assumption **[Q-1..Q-11 of M5]** |
| Mock data | banking provider `mock` only in dev/test; `none` otherwise (so `BANKING_DATA_UNAVAILABLE` is the production reality today) |

### 2.2 M6 Fraud Detection (backend `fraud/`, V8, V10)
| Item | Facts |
|---|---|
| Evidence tiers | `VERIFIED_FINDING` (deterministic fact), `SUSPICIOUS_INDICATOR` (ordinal strength `WEAK, MODERATE, STRONG`, uncalibrated), `INCONCLUSIVE` |
| Module status | `COMPLETED, INCONCLUSIVE, NOT_ASSESSED, ERROR` per module, with `reason_code` and `limitations` |
| Modules | `TAMPERING, DUPLICATE, SIGNATURE, PATTERNS, ANOMALY` (V10 widened the CHECK); flags `app.fraud.modules.*` **all false**; disabled = `NOT_ASSESSED` / `MODULE_DISABLED` |
| Band | `review_priority` `NONE_RAISED, ELEVATED, HIGH` from `PriorityCalculator`: ELEVATED needs at least one MODERATE+ indicator; HIGH needs two modules, or one STRONG plus a VERIFIED_FINDING from another module (non-image/signature indicator); one image or signature or anomaly indicator never exceeds ELEVATED; INCONCLUSIVE/NOT_ASSESSED never change the band. Documented as "not a probability, not a decision" |
| Run record | `fraud_analysis_runs`: `status`, `rules_version`, `config_hash`, `ocr_processed_at`, `m5_run_id`, `priority_contributions`, `modules_not_assessed`, `context`; findings with `tier, code, strength, evidence, regions, refs`; append-only; a `stale` flag is computed on read |
| Boundaries | signature = locate and quality only, never a comparison (F-2); near-duplicate disabled; tampering indicators capped WEAK; duplicates imported from M5 are "a fact, not proof of fraud" |
| Access | run/detail/history = ADMIN, REVIEWER; operator sees only the neutral referral status (`NOT_ANALYSED / ANALYSED / REFERRED_FOR_REVIEW`) |

### 2.3 M7 Anomaly Analysis (backend `anomaly/`, V9, V10)
Module `ANOMALY` inside the M6 register (no separate table). Detectors A1 amount outlier (`AMOUNT_HIGH_FOR_ACCOUNT`, `AMOUNT_LOW_FOR_ACCOUNT`), A2 `AMOUNT_STEP_CHANGE`, A4 frequency burst, A5 `NEW_PAYEE_FOR_ACCOUNT` (WEAK). Capped at MODERATE, never STRONG; `INCONCLUSIVE` on thin history (`INSUFFICIENT_*_HISTORY`); baselines from this system's own operator-confirmed records only; evidence references `BASELINE_RECORD / RECENT_RECORD / SAME_WINDOW` and `baselinePolicy anomaly.eligibility.1`; flag false; all thresholds are unvalidated assumptions with no labelled data.

### 2.4 Other existing assets and gaps
- **Legacy V1 tables** `risk_scores` (one row per cheque via `UNIQUE(cheque_id)`, numeric `fraud_score`, `composite_risk_score`, `decision` APPROVED/MANUAL_REVIEW/REJECTED) and `manual_reviews` (APPROVED/REJECTED/ESCALATED): empty, unused. `risk_scores` is **unsuitable** (not append-only, implies a numeric composite). M8 should add new tables and leave it untouched, as M6 did (F-6). `manual_reviews` belongs to M9.
- `audit_logs` (`entity_type, entity_id, action, performed_by, new_value JSONB, ip_address`): reused for M8 audit events.
- Roles: ADMIN, OPERATOR, REVIEWER (JWT, `@PreAuthorize`); OPERATOR access is own-uploads only where an image is involved.
- The AI service has no role in M8 (decisions are backend-only and offline).
- **Roadmap/architecture conflict:** `development-roadmap.md` (M8) and `architecture.md` §6 describe "a weighted composite score combining OCR confidence, validation, duplicate flags, tampering score, signature score and anomaly score" and `api-design.md` shows `compositeRiskScore` and `ocrConfidenceScore`. This conflicts with approved M6 decisions F-10/F-11 (no probability, no calibrated score, ordinal strengths) and with your instruction not to treat OCR confidence as fraud probability. This design therefore **replaces the numeric composite with a gate cascade** (section 4). `api-design.md` §2.3 and the roadmap would be updated when M8 is approved.

## 3. Why not a numeric composite score
A weighted sum needs weights and a scale that mean something. We have no labelled fraud outcomes, no base rate, and every detector threshold is a labelled assumption. A single number such as 0.61 would suggest a calibration that does not exist and would invite thresholds ("approve below 0.3") that nothing supports. Mixing in OCR confidence would also blend data quality with fraud evidence. So M8 uses **ordered gates over evidence classes and independence rules**, which is transparent, reproducible, and testable. If MassMutual later provides labelled outcomes, a calibrated model could be **evaluated as an additional input**; that is outside M8 and would need its own approval.

## 4. Architecture
```
 M5 validation_runs/results ─┐
 M5 confirmations (V6/V9)    ├──► DecisionInputs (read-only snapshot) ──► DecisionEngine (pure, deterministic) ──► decision_runs (append-only, V11)
 M6 fraud runs/modules/findings (incl. ANOMALY) ─┤                              ▲                                          │
 OCR extraction facts (data-quality only) ───────┘                  DecisionPolicy (configuration, versioned)             ├──► audit_logs
                                                                                                                      └──► API (role-gated)
```
- **Backend package** `com.massmutual.cheque.decision`: `DecisionInputs` (a read-only port like `AnomalyData`/`FraudData`), `DecisionEngine` (pure function: inputs + policy -> result, no I/O, no clock, no randomness), `DecisionPolicy` + `DecisionProperties` (`app.decision.*`), `DecisionService` (orchestration, persistence, audit), `DecisionController`.
- **No change to M5, M6, M7 or OCR code paths.** M8 only reads their stored rows; it never triggers an M5 or M6 run itself (a missing run is an input gap, not an automatic action) **[B-12]**.
- **Feature flag** `app.decision.enabled` ships `false` (disabled = `NOT_RUN`, consistent with the existing pattern).
- **Persistence (proposed V11, additive; V1-V10 untouched):**
  - `decision_runs`: `id, cheque_id, run_number (unique per cheque), status (COMPLETED/FAILED), recommendation, risk_category, decision_mode, policy_version, policy_config_hash, engine_version, m5_run_id, fraud_run_id, inputs_snapshot JSONB (ids, versions, statuses, ocr_processed_at, confirmation versions, module statuses, flags in force), reasons JSONB, limitations JSONB, requested_by, started_at, completed_at, error_code`; a CHECK that `status = COMPLETED` iff `recommendation` is set (the pattern from V8); append-only, never updated.
  - `decision_events` is **not** proposed; human actions use M9's `manual_reviews` and `audit_logs`.
- **API (proposed):** `POST /api/v1/cheques/{id}/decision` (ADMIN, REVIEWER: compute), `GET .../decision` (latest, ADMIN/REVIEWER), `GET .../decision/history` (ADMIN/REVIEWER), `GET .../decision-referral` (any role: neutral status only). The response carries no numeric probability or score field (a guard test, like F-10).
- **Frontend (later stage):** a decision panel next to the existing evidence panel, using the design system, with the notice "A recommendation, not a decision. A person must review."

## 5. Risk categories (not probabilities)
`risk_category` is a label for routing and display. It is derived from rules, never from a computed number.

| Category | Meaning | Derived from |
|---|---|---|
| `BLOCKED` | a MassMutual-confirmed critical rule failed (hard gate) | M5 `critical_failure` |
| `HIGH_CONCERN` | strong independent evidence needs prompt human review | M6 band `HIGH`, or a VERIFIED_FINDING plus a MODERATE+ indicator from another module |
| `ELEVATED_CONCERN` | evidence needs human review | M6 band `ELEVATED`, a VERIFIED_FINDING, or M5 FAIL/warnings |
| `NOT_ASSESSABLE` | evidence is missing, stale, errored or too thin to assess | gate G0 or G4 below |
| `NO_CONCERN_IDENTIFIED` | all required evidence assessed, nothing raised | all gates passed; **does not mean the cheque is genuine** |
There is no `LOW_RISK` or `SAFE` label.

## 6. Decision logic (gate cascade, evaluated in order; the first gate that fires fixes the recommendation)
**G0 Input integrity and freshness** -> `MANUAL_REVIEW`, category `NOT_ASSESSABLE`.
Fires on any of: no completed M5 run; no fraud run, or one that is `RUNNING`/`FAILED`; the M5 or M6 run is **stale** (its `ocr_processed_at` differs from the current OCR, or a confirmation changed after it, or the flag/config hash differs from the current one); an M5 rule or M6 module in `ERROR`; the AI service failed. Never fails open (`architecture.md` §7). Reasons name the missing or stale input and the action that fixes it (for example "run validation again").

**G1 Hard gate (deterministic, policy-confirmed only)** -> always `MANUAL_REVIEW` (approved B-3).
If M5 `critical_failure` is true (FAIL + CRITICAL; possible only when the rule's `policy-confirmed` flag is true) the cascade stops here with risk category `BLOCKED`. **Approved B-3: failures of `ACCOUNT_STATUS`, `CHEQUE_SERIES`, `CHEQUE_DATE` and `DUPLICATE` all route to `MANUAL_REVIEW`; rejection based on these rules is not implemented.** The per-rule mapping to `REJECT` originally proposed here was removed from the engine; a configuration that tries to set it fails at startup. The indicator path never overrides a hard gate in either direction.

**G2 Verified facts** -> `MANUAL_REVIEW`.
Any M6 `VERIFIED_FINDING` (for example an imported exact duplicate), or an M5 FAIL (WARNING severity), forces review. A fact is never turned into `REJECT` by M8: "a duplicate is a fact, not proof of fraud" (M6). Reasons cite the finding/rule codes and reference ids.

**G3 Indicators** -> `MANUAL_REVIEW` with a priority, never `REJECT`.
- M6 band `HIGH` -> `HIGH_CONCERN`; `ELEVATED` -> `ELEVATED_CONCERN`. These bands come straight from the existing calculator; M8 does not re-weight them.
- **Single weak indicator rule:** a lone `WEAK` indicator, or a lone indicator from one image/signature/anomaly module, does **not** by itself change the recommendation (band stays `NONE_RAISED`, as M6 already defines); it is listed as an informational reason and "does not by itself require review".
- **Aggregation of weak indicators** (several WEAK indicators across modules) is **not** applied by default. A rule such as "three WEAK indicators from two modules -> ELEVATED" is shown as PROPOSED only and ships **disabled** **[B-6]**, because nothing supports the count.
- M7 anomaly indicators enter only through the M6 band (they are `ANOMALY` module findings), so M8 adds no new anomaly logic and no double counting.

**G4 Assessment coverage and data quality** -> `MANUAL_REVIEW` unless satisfied.
Even with nothing raised, `APPROVE` requires that the modules a policy lists as **required** were `COMPLETED`, not `NOT_ASSESSED`, `INCONCLUSIVE` or `ERROR` **[B-4]**, and that the required M5 inputs were operator-confirmed and reliable (`MARKED_UNREADABLE` or unconfirmed required fields count as unassessed, as in M5). If not: `MANUAL_REVIEW`, category `NOT_ASSESSABLE`, reason `INSUFFICIENT_ASSESSMENT` naming each gap.

**G5 Approval** -> `APPROVE` (recommendation only).
Reached only if every gate passed, nothing was raised, required coverage is complete, and the policy for automatic recommendation is confirmed **[B-1, B-4, B-5]**. Category `NO_CONCERN_IDENTIFIED`. Otherwise (policy unconfirmed) the result is `MANUAL_REVIEW` with reason `APPROVAL_POLICY_NOT_CONFIRMED`.

### 6.1 Evidence classes and how each affects the outcome
| Evidence class | Source | Effect on the recommendation | Weight |
|---|---|---|---|
| Hard critical failure (confirmed policy) | M5 FAIL + CRITICAL | G1, always `MANUAL_REVIEW` (B-3) | decisive, deterministic |
| Verified finding / M5 FAIL warning | M5 rules, M6 VERIFIED_FINDING | forces `MANUAL_REVIEW` | forces review, never rejects |
| Suspicious indicator, STRONG/MODERATE | M6 modules (incl. ANOMALY) | via M6 band, `MANUAL_REVIEW` | ordinal, uncalibrated; independence rules only |
| Suspicious indicator, WEAK | M6, M7 | informational; no routing alone | none alone |
| INCONCLUSIVE | M5, M6 | cannot lower or raise concern; blocks `APPROVE` if the module is required | coverage only |
| NOT_ASSESSED | M6 (disabled, missing input) | same as INCONCLUSIVE; blocks `APPROVE` if required | coverage only |
| ERROR | M5, M6 | G0 -> `MANUAL_REVIEW` | fail safe |
| OCR confidence | OCR/M5 evidence | data quality only: a low-confidence or unreliable required field needs human verification; **never enters the category, band or reasons as risk** | none as risk |
"Weight" here means ordinal precedence, not numbers: no arithmetic combines evidence classes.

## 7. INCONCLUSIVE and NOT_ASSESSED, precisely
- They are **absence of evidence**, shown as such, never as clean and never as suspicious.
- They never create `REJECT`, never raise the category, and never lower it.
- They can **prevent `APPROVE`**: a module the policy lists as required that is not `COMPLETED` forces `MANUAL_REVIEW` (G4). Approved B-4 default: the policy lists **no** required module, so a `NOT_ASSESSED` module (for example one switched off) does not by itself block approval and is shown as information. An `INCONCLUSIVE` or `ERROR` module or finding, a missing, stale or failed fraud RUN, and any missing, stale, errored or inconclusive validation evidence still block approval.
- `NOT_ASSESSED` with reason `MODULE_DISABLED` and `NOT_ASSESSED` with `AI_SERVICE_UNAVAILABLE` are distinguished in the reasons because the remedies differ.
- `INCONCLUSIVE` from thin M7 history (`INSUFFICIENT_*_HISTORY`) is a normal state for new accounts and is shown with the history size, never as a warning sign.

## 8. Explainable decision reasons
Every result carries an ordered list of reason objects:
`{code, category (HARD_GATE | VERIFIED_FACT | INDICATOR | COVERAGE | DATA_QUALITY | POLICY | INPUT), effect (FORCES_REJECT | FORCES_REVIEW | RAISES_PRIORITY | INFORMATIONAL | BLOCKS_APPROVAL), source {module or rule, finding/result ids}, refs, limitations, text_key}`.
- The decisive gate and every contributing item are listed; **informational items are shown too**, so a reviewer sees what did not matter.
- Human wording comes from fixed message templates keyed by `code` (no free text built from cheque content, so no names or account numbers in reasons).
- Always present: the notice "Recommendation only; indicators are not proof of fraud", the list of **not assessed** modules and why, the `policy_version`, and "what would change this result" for coverage gaps (for example "re-run validation", "confirm the payee").
- The result is reproducible: the stored `inputs_snapshot` + `policy_version` + `engine_version` re-derive the same recommendation (a replay test).

## 9. Audit trail requirements
- `decision_runs` is **append-only**: a new computation adds a row; rows are never edited or deleted by application code; `ON DELETE CASCADE` from the cheque, like V8.
- Each row records who requested it, when, the exact input run ids and statuses, the policy version and a **config hash** (flags and thresholds in force), engine version and `rules_version`s of M5/M6, so any decision can be explained later even after configuration changes.
- `audit_logs` events (no secrets, no cheque contents, no account numbers or payee names): `DECISION_COMPUTED` (cheque id, run id, recommendation, category, policy version), `DECISION_VIEWED` (detail/history), `DECISION_FAILED` (error code only). Reading the evidence behind a decision remains audited the way the M6 image read is.
- Any human action on a recommendation (accept, override, escalate) is **M9**; M8 only reserves the link (`decision_run_id`) and requires that an override carries a mandatory reason and the reviewer id **[B-9]**.
- Retention follows the platform policy (M10); there is **no encryption at rest in the dev stack, which remains a compliance blocker for production** (already recorded for M6).

## 10. Role-based access
| Action | ADMIN | REVIEWER | OPERATOR |
|---|---|---|---|
| Compute a decision | yes | yes | no |
| View full recommendation, reasons, evidence | yes | yes | no |
| View history | yes | yes | no |
| Neutral referral status only (`NOT_ANALYSED / ANALYSED / REFERRED_FOR_REVIEW`) | yes | yes | yes (as for M6: any authenticated role; whether to restrict operators to their own uploads is open) |
| View/edit policy configuration | view only through config files; no UI edit in M8 | no | no |
- Enforced with `@PreAuthorize` in the backend (the UI also hides detail but is not relied on). Anonymous gets 401; OPERATOR gets 403 on detail, as for M6.
- The operator must not see a score, category or recommendation that could be read as an accusation or approval, exactly as for M6 (the existing neutral wording is reused).
- Separation of duties **[B-10]**: whether the person who uploaded or confirmed values may also act as the final reviewer for that cheque.
- No role can change or delete a stored decision.

## 11. Edge cases and failure handling
| Case | Behaviour |
|---|---|
| No M5 run, or M5 run `FAILED` | G0 -> `MANUAL_REVIEW`, `NOT_ASSESSABLE`, reason names the gap |
| M6 run missing, `RUNNING`, or `FAILED`, or the run times out | same; M8 never starts a run **[B-12]** |
| M5/M6 run stale (new OCR, changed confirmation, changed config hash) | G0 -> review with `STALE_INPUT`; the user is told to re-run |
| Module disabled (flag false) | `NOT_ASSESSED` (not an error); blocks `APPROVE` only if required |
| Conflicting evidence (M5 PASS but M6 verified duplicate) | the stricter gate wins; both are listed |
| `critical_failure` true while a policy flag is later switched off | the stored run keeps its snapshot; a re-run uses current policy; both versions are visible in history |
| Duplicate cheque (same file or reference) | VERIFIED_FACT -> `MANUAL_REVIEW`, never auto `REJECT` |
| Amount figures vs words disagree | no M8 rule; this is an M5/OCR data-quality matter, shown if M5 raises it |
| OCR confidence low | DATA_QUALITY reason: human verification of that field; no change to concern |
| Thin history (new account) | `INCONCLUSIVE`, informational |
| Concurrent computations | one `RUNNING` per cheque is not needed (computation is fast and pure); the unique `(cheque_id, run_number)` serialises writers; the latest completed run is the current one |
| Engine/database error | `FAILED` row with an error code, result shown as `MANUAL_REVIEW`/`NOT_ASSESSABLE`, never an approval |
| Unknown enum value or malformed stored JSON | treated as `ERROR` for that input (G0), logged by code only |
| Policy/config invalid at startup | startup fails (pattern used by the banking provider check); flags default to disabled |
| Mock banking data present | M5 already refuses it outside dev/test; M8 records `banking_source` in the snapshot and adds a `DEVELOPMENT_DATA` limitation when it is `mock` |
| Clock/time-zone | the engine has no clock input; timestamps are written by the service |
| Backward compatibility | no M1-M7 endpoint, table, enum, flag or UI changes; `risk_scores` and `manual_reviews` untouched; existing `GET /cheques/{id}` shape unchanged (any `decision` field is added later as optional) |

## 12. Business decisions required from MassMutual (none is invented here)
| ID | Decision | PROPOSED default (not approved) |
|---|---|---|
| B-1 | Does M8 only recommend, or may any outcome be automatic? | Recommendation only; no automatic approve/reject. **APPROVED 2026-11-30.** |
| B-2 | Meaning and use of `APPROVE` (what must a human still check?) | `APPROVE` = "No concern identified under the configured checks", never "verified genuine". **APPROVED 2026-11-30.** |
| B-3 | Which M5 rules may drive `REJECT`, versus `MANUAL_REVIEW` (and confirmation of the underlying policies Q-1..Q-11) | ACCOUNT_STATUS, CHEQUE_SERIES, CHEQUE_DATE and DUPLICATE failures all route to `MANUAL_REVIEW`; no rejection based on these rules. **APPROVED 2026-11-30.** |
| B-4 | Required evidence coverage for `APPROVE` (which M5 confirmations and which M6/M7 modules) | Fresh validation and all four operator confirmations required; a completed M6/M7 module is NOT mandatory; missing, stale, errored or inconclusive required validation evidence blocks `APPROVE`. **APPROVED 2026-11-30.** |
| B-5 | Whether anything other than a hard gate may ever lead to `REJECT` | No: soft evidence never produces `REJECT` (indicators may only route to `MANUAL_REVIEW` by the deterministic rules). **APPROVED 2026-11-30.** |
| B-6 | Whether several WEAK indicators may escalate, and the count/independence rule | Disabled **Project-owner default recorded 2026-11-30 (disabled); not a MassMutual approval.** |
| B-7 | Amount materiality (for example, extra scrutiny above an amount), if any | None; not proposed because no data supports a number |
| B-8 | Review queue priorities and service-level targets for `HIGH_CONCERN` vs `ELEVATED_CONCERN` | Display only **Project-owner default recorded 2026-11-30 (labels only); not a MassMutual approval.** |
| B-9 | Override rules: who may override a recommendation, mandatory reason, second approval | Mandatory reason and reviewer id; second approval undecided **Project-owner default recorded 2026-11-30 (mandatory reason and reviewer ID only); the second-approval requirement stays undecided and needs formal MassMutual approval.** |
| B-10 | Separation of duties between uploader, confirmer and final reviewer | Undecided |
| B-11 | Enabling M6/M7 modules (needs evaluation evidence and explicit approval, F-12) and the evidence standard required | Not part of M8 **Project-owner default recorded 2026-11-30 (all modules stay disabled); the evidence standard and any activation need formal MassMutual approval.** |
| B-12 | Whether M8 may trigger missing M5/M6 runs, or only report them as gaps | Report only **Project-owner default recorded 2026-11-30 (report only); not a MassMutual approval.** |
| B-13 | Retention and encryption requirements for decision records and reasons | Platform policy (M10); production encryption is a prerequisite |
| B-14 | Regulatory expectations on explainability, adverse-action wording and complaint handling | Undecided; templates are fixed text, reviewed by compliance |
| B-15 | What the customer or operator may be told, and when | Neutral status only |

## 13. Assumptions made in this design
1. M5/M6/M7 stored outputs are the only inputs; M8 does not re-run any analysis.
2. Today's evidence is largely `NOT_ASSESSED`; the design must be safe in that state.
3. No labelled fraud outcomes exist, so no accuracy, detection rate or calibration can be claimed for M8. M8's own behaviour is verified by deterministic tests of the rules, not by outcome data.
4. Rupee amounts, India date policy and mock banking remain development assumptions inherited from M5/M7.
5. A reviewer will use the existing evidence panel; M8 adds a reasoned recommendation, not a new evidence source.
6. IDRBT data are not used for M8 development or tests (same rule as M6); tests use generic in-memory fixtures only.

## 14. Proposed implementation stages (after approval; each gated and green before the next)
0. Freeze this design and the decisions in section 12 (including answers to B-1 to B-6 at least).
1. Engine only: `DecisionEngine`, `DecisionInputs` port, policy properties, reason catalogue; unit tests for every gate, evidence class, INCONCLUSIVE/NOT_ASSESSED and fail-safe case; shipped-configuration test (flag false); guard tests (no numeric score/probability field, no OCR confidence in reasons, no path from WEAK alone to REJECT).
2. V11 migration and persistence (H2 and real PostgreSQL), `decision_runs` constraints, append-only test.
3. Service, audit events, role-gated controller, neutral referral; integration tests for 401/403/200 and staleness.
4. Frontend decision panel (design-system compliant) and wording tests.
5. Full-stack check on a throwaway stack with generic numeric-noise fixtures (the M7 pattern), documentation and roadmap/API updates.
Not included: any change to OCR, M5/M6/M7 logic, or flags; no module enablement; no automatic actions.

## 15. Risks and limitations
- With all modules off, M8 routes everything to manual review: correct but not yet useful for throughput. Usefulness depends on business decisions B-3/B-4 and on M6/M7 evaluation.
- The cascade encodes policy; a wrong policy is a wrong decision. Hence policy as versioned configuration, replayable snapshots, and conservative defaults.
- Reviewers may over-trust "NO_CONCERN_IDENTIFIED": wording, UI treatment and training must say it is not verification.
- Staleness rules add friction (re-runs); they prevent decisions on outdated data.
- Without encryption at rest and a retention policy, stored decisions are a compliance gap in production.

## 16. Implementation notes (2026-11-30)
What was built: package `com.massmutual.cheque.decision` (`DecisionModel`, pure `DecisionEngine`, `DecisionProperties`, read-only `DecisionData` port with `JpaDecisionData`, append-only `DecisionRun` + repository, `DecisionService`); `DecisionController` (the four endpoints of section 4); `DecisionDtos`; migration `database/migrations/V11__decision_runs.sql`; the `app.decision` block (`enabled: false`, `approval-policy-confirmed: false`, empty `critical-rule-mapping`, no required fraud module); frontend `DecisionPanel` on the Fraud Analysis page (ADMIN/REVIEWER) and `computeDecision`/`getDecision` in `api.ts`.
Refinements made while implementing, all in the fail-safe direction (they only move a cheque toward MANUAL_REVIEW):
1. The hard gate G1 is evaluated whenever the M5 evidence itself is usable, even if the fraud run is missing.
2. (Superseded by section 17.) An earlier version required at least one COMPLETED fraud module before approval; the approved B-4 default does not, so that requirement was removed.
3. INCONCLUSIVE evidence (an INCONCLUSIVE module or finding) always blocks approval, not only when the module is required.
4. A MODERATE-or-stronger indicator forces review even if the stored M6 band disagrees.
5. (Superseded by section 17.) `REJECT` is no longer reachable at all; `APPROVE` remains reachable only when `approval-policy-confirmed` is switched on, which has not been done.
The V11 migration is applied by Flyway only on PostgreSQL; the backend tests use H2 with the schema generated from the entities.

## 17. Approved business decisions B-1 to B-5 (2026-11-30) and how they are implemented
Approved by the project owner at the proposed defaults, for the project implementation. B-6 to B-15 are NOT approved. This section supersedes any earlier text in this document that says otherwise.
| ID | Approved policy | Implementation |
|---|---|---|
| B-1 | Recommendation only. No automatic approval, rejection, payment or cheque processing action. | Every `decision_runs` row has `decision_mode = RECOMMENDATION_ONLY` (CHECK constraint). The decision package cannot reference the cheque repository or change a cheque; a test checks the cheque, M5 runs, M6 runs and confirmations are unchanged after a computation. `app.decision.enabled` stays `false`. |
| B-2 | `APPROVE` is described as "No concern identified under the configured checks"; a cheque is never described as verified genuine. | Panel wording and risk category `NO_CONCERN_IDENTIFIED`; scope tests reject words such as genuine and authentic in the decision code and panel. |
| B-3 | `ACCOUNT_STATUS`, `CHEQUE_SERIES`, `CHEQUE_DATE` and `DUPLICATE` failures all route to `MANUAL_REVIEW`; no rejection based on these rules. | Gate G1 always returns `MANUAL_REVIEW` with category `BLOCKED`. The per-rule mapping and `FORCES_REJECT` were removed; `app.decision.critical-rule-mapping` accepts only `MANUAL_REVIEW` and fails startup otherwise; the shipped YAML no longer contains the key. |
| B-4 | Require fresh validation and all four operator confirmations. A completed fraud module is not mandatory. Missing, stale, errored or inconclusive required validation evidence blocks `APPROVE`. Other safety gates preserved. | `required-confirmations` = account number, payee, date, amount; `required-fraud-modules` empty; the `NO_FRAUD_MODULE_ASSESSED` rule was removed. Kept: fraud run missing, running, failed, stale or containing an error; INCONCLUSIVE module or finding; verified facts; M5 failures; MODERATE-or-stronger indicators; the M6 band. |
| B-5 | Soft evidence cannot independently produce `REJECT`; weak or moderate indicators may only route to `MANUAL_REVIEW` under the approved deterministic rules; no probability or invented score. | The engine has no path to `REJECT`. A MODERATE-or-stronger indicator, or an M6 band of ELEVATED or HIGH, routes to `MANUAL_REVIEW`; a lone WEAK indicator is listed but does not by itself route (aggregation of weak indicators is B-6, not approved). |
Still open after the 2026-11-30 project-owner defaults (section 18): B-7 (amount materiality), B-9 second approval, B-10 (separation of duties), B-11 evidence standard and activation, B-13 (retention and encryption), B-14 (regulatory explainability), B-15 (what operators and customers may be told). Also not decided by these approvals: switching `approval-policy-confirmed` on, and enabling the engine.

## 18. Project-owner defaults recorded for B-6, B-8, B-9, B-11 and B-12 (2026-11-30)
**Approved by project owner - 2026-11-30.** Recorded project defaults, not formal MassMutual approvals. They describe behaviour that is already built or belongs to a later milestone; no implementation change accompanies them.
| ID | Project-owner default | Implementation state |
|---|---|---|
| B-6 | Weak-indicator aggregation stays disabled | Already true: a lone weak indicator, or several, never routes a cheque; the engine has no aggregation rule |
| B-8 | Display concern labels only; no queue service levels or alerts defined | Already true: the panel shows the risk category label; queues belong to M9 |
| B-9 | Every override records a mandatory reason and reviewer ID; second approval undecided | Not implemented in M8 (recommendation only, B-1); override recording is part of M9 |
| B-11 | All M6 and M7 fraud modules stay disabled | Already true: all five module flags are false; the evidence standard and any activation need formal MassMutual approval |
| B-12 | M8 reports missing or stale M5, M6 and M7 analysis only and never triggers it | Already true: the decision package calls no analysis service (test-enforced) |
Pending formal MassMutual decisions: B-7, B-9 second approval, B-10, B-11 evidence standard and activation, B-13, B-14, B-15. The full record is in `docs/M8-BUSINESS-DECISIONS-B1-B5-REVIEW.md` sections 11 to 13.

