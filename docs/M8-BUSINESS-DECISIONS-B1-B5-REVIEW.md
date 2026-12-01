# M8 business decisions B-1 to B-5: review document for MassMutual stakeholders

Date: 2026-11-30. Source: `docs/M8-RISK-DECISION-DESIGN.md`, section 12 (rows B-1 to B-5), and the M8 implementation as built.
**Status (updated 2026-11-30): B-1 to B-5 were APPROVED at their proposed defaults by the project owner, for the project implementation (see section 9). B-6, B-8, B-9 (partly), B-11 (partly) and B-12 were then recorded as project-owner defaults, "Approved by project owner - 2026-11-30" (section 11). None of these is a formal MassMutual approval. B-7, B-10, B-13, B-14 and B-15, the B-9 second-approval requirement and the B-11 evidence standard remain unresolved and pending formal MassMutual decisions (section 12).** The review text below is unchanged; where a choice was described as needing MassMutual confirmation, the confirmations listed in section 6 by MassMutual role holders are not recorded in this repository.
Nothing in the code, database, configuration or other documentation was changed to produce this review.

## 0. How to read this document
- **What M8 is today:** a recommendation engine. For one cheque it reads the stored results of validation (M5), fraud analysis (M6) and anomaly analysis (M7) and says either `APPROVE`, `MANUAL_REVIEW` or `REJECT`, with reasons. It does not change the cheque, pay, return or reject anything, and nothing in the system acts on its output yet (the review queue and manual decision screens are M9, not built).
- **What it does with today's settings:** the engine is switched off (`app.decision.enabled=false`). If it were switched on with the settings below, **every cheque would be recommended for manual review**, because no approval policy is confirmed, no rule may recommend rejection, and no fraud-analysis module is switched on.
- **The five decisions are linked.** B-1 (may anything be automatic) frames everything. B-2 and B-4 decide when `APPROVE` can ever appear. B-3 and B-5 decide when `REJECT` can ever appear.
- **Who decides:** these are business, risk and compliance decisions. Engineering can implement any choice below, but should not choose it. Section 6 lists who should confirm each one.

| ID | Short question | Today's setting (proposed default) | Needs MassMutual confirmation to change? |
|---|---|---|---|
| B-1 | Recommend only, or may something be automatic? | Recommendation only | Yes |
| B-2 | What does `APPROVE` mean? | "No concern identified under the configured checks", never "verified genuine" | Yes |
| B-3 | Which rules may recommend `REJECT`? | None; all go to manual review | Yes |
| B-4 | What must have been checked before `APPROVE` is possible? | Validation fresh and the four operator confirmations done; no fraud module required | Yes |
| B-5 | May anything other than a hard rule failure lead to `REJECT`? | No | Yes |

---

## B-1. Recommendation only, or may any outcome be automatic?

### 1. Exact question and proposed default (from the design)
- **Question:** "Does M8 only recommend, or may any outcome be automatic?"
- **Proposed default:** "Recommendation only; no automatic approve/reject."

### 2. In simple language
When the system says "this cheque looks fine", does a person still have to press the button, or may the system pass the cheque on by itself? And when it says "reject", does a person still have to agree?
**Example:** a REVIEWER opens a Rs. 4,50,000 cheque. The system says "no concern identified". Under the default, the reviewer still records the decision. If automatic outcomes were allowed, such a cheque could move on without anyone looking at it.

### 3. Choices and consequences
| Choice | What it means | Consequences |
|---|---|---|
| **A. Recommendation only (default)** | Every outcome is advice to a person | Safest. Slower: every cheque still needs a person. Nothing automatic can be wrong because nothing is automatic. |
| **B. Automatic approval of a defined low-risk class** | For example, cheques that pass every check and are below a stated amount move on without a reviewer | Faster, but a wrong "no concern" becomes an unreviewed payment. Needs B-2, B-4 and an amount limit (design B-7, not in B-1 to B-5) and evidence that the checks work. None of the fraud checks has been evaluated against labelled data, so there is currently no evidence base for this. |
| **C. Automatic rejection of a defined class** | For example, confirmed critical rule failures are rejected without review | A wrong rejection is customer-facing and may breach regulatory or contractual duties. Needs B-3, a complaint and appeal route, and customer-notice wording (B-14, B-15). |
| **D. Hybrid** | Automatic routing between review queues only (no approve or reject) | Reasonable middle path: the system can sort by priority without deciding. |

**Technical reality:** the engine has no code that changes a cheque's status or triggers any action. Choices B and C are therefore not a configuration switch: they would need new development (status transitions, queue and override handling from M9, extra tests and audit) and a fresh approval.

### 4. Security, audit and operational risks
- **Audit:** an automatic outcome needs its own audit trail showing which policy version and inputs produced it. The decision record already stores policy version, a configuration hash, input ids and reasons, but the audit trail for who accepted or overrode a recommendation does not exist until M9.
- **Security:** an automatic path becomes a target for manipulation (a person who can influence the inputs, such as operator confirmations, could steer the outcome). Operator confirmations are a key input that a single person controls.
- **Operational:** staff may over-trust "no concern identified" (automation bias). Without a human in the loop, errors surface only through complaints.
- **Regulatory:** automated decisions about customers may carry explainability and adverse-action duties (see B-14 in the design).

### 5. Needs MassMutual confirmation?
**Yes, any change from the default.** Required: business owner for cheque operations, risk or fraud owner, compliance and legal. The default (recommendation only) needs no confirmation to keep, but its confirmation should still be recorded.

---

## B-2. What does `APPROVE` mean, and what must a human still check?

### 1. Exact question and proposed default
- **Question:** "Meaning and use of `APPROVE` (what must a human still check?)"
- **Proposed default:** "`APPROVE` = 'no concern identified under the configured evidence', never 'verified genuine'."

### 2. In simple language
`APPROVE` can easily be read as "this cheque is genuine". It cannot mean that. The system only knows that none of its checks raised anything. A check that was switched off, could not run or had too little history says nothing.
**Example:** a cheque from an account with three earlier cheques: the amount-pattern check says "not enough history" (inconclusive) and the signature check is not performed. "No concern identified" there is weak. Writing "Approved" on screen would overstate it.

### 3. Choices and consequences
| Choice | What it means | Consequences |
|---|---|---|
| **A. "No concern identified under the configured checks" (default)** | A neutral label, shown with the list of what was and was not assessed | Honest and defensible. Reviewers still decide. Wording may need compliance review. |
| **B. "Approved for processing" once a person agrees** | `APPROVE` is only a pre-fill; a named person records approval | Clear accountability. Requires the M9 decision screen and an override reason when disagreeing. |
| **C. "Pre-approved, straight through"** | `APPROVE` lets a cheque continue without a person | This is B-1 choice B; see its consequences. |
| **D. Also require a human checklist** | For example, "reviewer has looked at the image, amount and signature" | Stronger evidence of human care; slower. Needs a checklist and audit fields (not built). |

### 4. Security, audit and operational risks
- **Audit:** if `APPROVE` is recorded as a decision rather than a recommendation, a dispute will ask "who decided and on what basis". The current record shows the basis but not a person's sign-off.
- **Operational:** inconsistent wording across screens, reports and customer letters would create liability. One agreed term should be used everywhere.
- **Security:** the operator sees only a neutral status, never `APPROVE` or its reasons. That separation should be kept so an uploader cannot learn what makes a cheque pass.

### 5. Needs MassMutual confirmation?
**Yes.** Required: cheque-operations owner and compliance or legal (the wording and what it implies). Keep the default wording until they confirm.

---

## B-3. Which M5 rules may drive `REJECT`, rather than `MANUAL_REVIEW`?

### 1. Exact question and proposed default
- **Question:** "Which M5 rules may drive `REJECT`, versus `MANUAL_REVIEW` (and confirmation of the underlying policies Q-1..Q-11)"
- **Proposed default:** "all rules map to `MANUAL_REVIEW`; no `REJECT` until confirmed."

### 2. In simple language
Validation has six rules. Four can be made "critical" once MassMutual confirms the policy behind them: `ACCOUNT_STATUS` (account closed or frozen), `CHEQUE_SERIES` (cheque number outside the issued or a cancelled series), `CHEQUE_DATE` (expired or future-dated) and `DUPLICATE` (the same file or the same cheque reference seen before). For each, someone must decide: if this rule definitely fails, should the system recommend rejecting the cheque, or still send it to a person?
**Example (invented):** a cheque dated 14 months ago fails the date rule. If the bank's validity period really is 3 months, rejection may be right. But the 3-month period in the system is a **development assumption**, not MassMutual's policy (M5 question Q-1). Recommending rejection on an assumed policy could reject valid cheques.

### 3. Choices and consequences (per rule, using the configuration key `app.decision.critical-rule-mapping`)
| Choice | Consequences |
|---|---|
| **A. All rules stay `MANUAL_REVIEW` (default)** | No rejection recommendation can ever appear. A person always decides. Safe, but reviewers see rule failures that could have been sorted automatically. |
| **B. Some rules map to `REJECT`** (for example only `ACCOUNT_STATUS`) | Rejection becomes recommended for those rules when they fail at critical severity. Each chosen rule needs its underlying business policy confirmed first (for the date rule, the validity period, future-dated treatment, tolerance and jurisdiction; for the account rule, an authoritative banking data source). |
| **C. All four rules map to `REJECT`** | Highest throughput, highest risk of wrongly rejecting legitimate cheques (for example a genuine re-presented cheque flagged as a duplicate, or a post-dated cheque the policy allows). Not recommended without evidence and an appeal route. |

**Two facts that limit what B and C can do today:**
1. A rule can only fail at critical severity if its own flag `app.validation.policy-confirmed.<RULE>` is true. All four ship false. Setting only the M8 mapping would change nothing; the M5 policy confirmation (questions Q-1 to Q-11 in the M5 design) comes first.
2. As configured today, no production banking data source exists (the provider is `none`; the mock source is for development and testing only). Rules that depend on banking data therefore cannot reach a confirmed critical failure in production until a real source is approved and connected.
A duplicate is also, by M6's own wording, "a fact, not proof of fraud": a rejection recommendation on a duplicate needs a clear rule for legitimate re-presentment.

### 4. Security, audit and operational risks
- **Audit:** every decision stores the policy version and a configuration hash, so a later review can show which mapping was in force. A change to the mapping must itself be a controlled, recorded change.
- **Operational:** wrongful rejections create customer complaints, returned-cheque charges and possible regulatory exposure; there is no appeal or override process until M9.
- **Security:** a rule that depends on data an operator can edit (operator-confirmed values feed several rules) can be used to push a cheque toward or away from rejection. Mapping a rule to `REJECT` raises the value of tampering with its inputs.
- **Configuration risk:** the mapping is a configuration value; it should be changed only through a controlled release with approval, never by editing a running system.

### 5. Needs MassMutual confirmation?
**Yes, for every rule and for the policies underneath it.** Required: risk or fraud owner, cheque-operations owner, compliance or legal, and whoever owns the banking reference data for the account and cheque-series rules. Until then keep `MANUAL_REVIEW`.

---

## B-4. What evidence must exist before `APPROVE` is possible?

### 1. Exact question and proposed default
- **Question:** "Required evidence coverage for `APPROVE` (which M5 confirmations and which M6/M7 modules)"
- **Proposed default:** "M5 fresh and confirmed; no M6/M7 module required until evaluated."

### 2. In simple language
Before the system can say "no concern identified", which checks must have actually been done? There are two groups: (1) things a person must confirm on the cheque (account number, payee, date, amount) and a validation run that is up to date; (2) fraud and anomaly modules (image integrity, duplicate evidence, signature region, unusual patterns, amount anomalies) that must have run and finished.
**Example (invented):** a cheque where the operator confirmed everything and validation is current, but all fraud modules are switched off. Does "nothing raised" count? Under the engine's current rule, no: at least one fraud module must have been completed, otherwise approval is impossible no matter what is configured.

### 3. Choices and consequences
| Choice | Consequences |
|---|---|
| **A. Default: four confirmations and fresh validation; no module required** (`required-confirmations` = account number, payee, date, amount; `required-fraud-modules` empty) | Since the engine also requires at least one completed fraud module, and all modules are off today, **no cheque can be recommended `APPROVE` until a module is enabled**. Enabling a module needs evaluation evidence and explicit approval (M6 rule F-12; design B-11). |
| **B. Require specific modules** (for example `DUPLICATE`, which is deterministic) | Approval only when those modules completed. Tighter, so fewer approvals. A module that is later switched off silently stops approvals (cheques fall back to manual review). |
| **C. Require all five modules** | Strongest coverage and the lowest throughput; one failing or disabled module blocks approvals. Suits a pilot. |
| **D. Fewer confirmations** (for example drop `AMOUNT`) | Faster operators, but amount-based checks (M7) and the amount on the cheque would be unconfirmed, weakening what "no concern" means. Not recommended. |
| **E. Treat "not assessed" as acceptable** | Contradicts the principle that missing evidence never approves; the engine does not allow it for the evidence classes above. Listed only so it is explicitly rejected. |

Related fixed rules (not choices): validation must be current (not out of date with the latest text or confirmations), any inconclusive module or finding blocks approval, and a moderate-or-stronger indicator forces review.

### 4. Security, audit and operational risks
- **Audit:** the configuration hash recorded with each decision includes the module flags and thresholds in force, so changing coverage later is visible in history.
- **Security:** the four operator confirmations are a key input that a single person controls. If approval depends on them, consider a second-person check (design B-10), because a mistaken or dishonest confirmation can make a cheque look complete.
- **Operational:** staleness is deliberate; re-running validation after any change adds friction. Staff need clear guidance on why a recommendation shows "out of date".
- **Governance:** B-4 cannot be settled alone, because it depends on whether any fraud module is allowed to run (B-11) and on the standard of evidence that justifies it. Today nothing has been evaluated against labelled data.

### 5. Needs MassMutual confirmation?
**Yes.** Required: cheque-operations owner (which confirmations are practical), risk or fraud owner (which modules must count), compliance (the evidence standard) and engineering for feasibility. Until confirmed the default applies, which means no approval recommendations.

---

## B-5. May anything other than a hard rule failure ever lead to `REJECT`?

### 1. Exact question and proposed default
- **Question:** "Whether anything other than a hard gate may ever lead to `REJECT`"
- **Proposed default:** "No: indicators never reject."

### 2. In simple language
A "hard gate" is a rule failure confirmed under a policy MassMutual has approved (B-3). Everything else the system finds is softer: facts (such as a duplicate file) and indicators (such as an unusually large amount for the account or a repeated payee). The question is whether any combination of these may ever be enough to recommend rejection.
**Example (invented):** a cheque is a duplicate of an earlier file and also has an unusually high amount for the account. Should the system recommend rejection on those two together, or send it to a person, who decides? Today it is always a person.

### 3. Choices and consequences
| Choice | Consequences |
|---|---|
| **A. No: only a confirmed hard gate can ever recommend `REJECT` (default)** | Softer evidence can only raise priority for a person. Clear and defensible. A cheque that is obviously fraudulent on soft evidence still waits for a person. |
| **B. Allow `REJECT` for a verified fact plus strong independent indicators** (for example the M6 "high concern" case) | Needs a precise written rule, evidence that those combinations indicate fraud and an appeal route. **There is no labelled data, base rate or calibration for any indicator**, so false rejections cannot be estimated. |
| **C. Allow `REJECT` from indicators alone** | Not recommended. Indicators are uncalibrated and by design never proof; one weak indicator must never decide. |

**Technical reality:** the engine has no path from indicators or facts to `REJECT`. Choices B and C need code, new tests and a fresh approval, not just configuration.

### 4. Security, audit and operational risks
- **Audit:** a rejection from soft evidence would be hard to explain later because the underlying signals are heuristic.
- **Security and fairness:** heuristic signals (new payee, unusual amount) can correlate with legitimate behaviour such as a first payment to a new supplier; automated rejection could affect some customers unfairly, which raises regulatory and reputational risk.
- **Operational:** if rejections rise because of soft signals, complaint handling and returned-cheque volumes rise; the system has no way yet to measure its own error rate.

### 5. Needs MassMutual confirmation?
**Yes, for any change.** Required: risk or fraud owner, compliance or legal, and senior management sign-off for any policy that lets soft evidence reject. Without confirmed evaluation evidence, the default should stay.

---

## 6. Who needs to confirm what
| Decision | Business owner (cheque operations) | Risk / fraud | Compliance / legal | Technology / security | Notes |
|---|---|---|---|---|---|
| B-1 | confirm | confirm | confirm | consult | Any automatic outcome also needs M9 and a new build |
| B-2 | confirm | consult | confirm (wording) | consult | Wording must be consistent across screens and letters |
| B-3 | confirm | confirm | confirm | consult (data source) | Also needs M5 policy confirmations Q-1..Q-11 and a real banking data source for banking-based rules |
| B-4 | confirm | confirm | confirm (evidence standard) | consult (feasibility) | Linked to enabling modules (B-11) |
| B-5 | consult | confirm | confirm | consult | Needs evaluation evidence before anything but "No" |
(These roles are suggestions, not named individuals; MassMutual decides who holds each role.)

## 7. How a confirmed answer would be applied (for planning only)
| Decision | Where it lives | Change needed |
|---|---|---|
| B-1 | design and future M9 workflow | Default: nothing. Automatic outcomes: new development |
| B-2 | `app.decision.approval-policy-confirmed`, screen wording | Configuration plus wording review; `true` lets a clean, fully covered cheque be recommended `APPROVE` |
| B-3 | `app.decision.critical-rule-mapping` and `app.validation.policy-confirmed.<RULE>` | Configuration, each through a controlled release |
| B-4 | `app.decision.required-confirmations`, `app.decision.required-fraud-modules`, module flags | Configuration (module flags also need evaluation evidence and approval) |
| B-5 | engine code | Default: nothing. Anything else: code, tests, approval |
Every change should be a recorded, approved release. Each stored decision records the policy version and a configuration hash so past decisions stay explainable.

## 8. Engineering note (an observation, not a decision)
Keeping every default (A in each section) is the only combination for which no unevaluated component can influence a customer outcome. The cost is throughput: with all defaults, nothing can be recommended `APPROVE` and nothing `REJECT`. The decisions most likely to unlock value safely are B-4 (which checks must count) together with the separate decision on enabling and evaluating fraud modules (B-11), because without at least one assessed module `APPROVE` stays unreachable.

## 9. Decision record
Approved 2026-11-30 by the project owner (user) for the project implementation. Approved in these words: B-1 recommendation-only, no automatic approval, rejection, payment or cheque processing action; B-2 APPROVE described only as "No concern identified under the configured checks", never as verified genuine; B-3 ACCOUNT_STATUS, CHEQUE_SERIES, CHEQUE_DATE and DUPLICATE failures all route to MANUAL_REVIEW and no rejection is implemented from these rules; B-4 fresh validation and all four operator confirmations required, a completed fraud module not mandatory, and missing, stale, errored or inconclusive required validation evidence blocks APPROVE; B-5 soft evidence cannot independently produce REJECT.
| ID | Choice selected | Conditions or limits | Approved by (role) | Date | Policy version assigned |
|---|---|---|---|---|---|
| B-1 | A. Recommendation only | No automatic action of any kind; `app.decision.enabled` stays false | Project owner (user) | 2026-11-30 | m8.policy.b1-b5-defaults |
| B-2 | A. "No concern identified under the configured checks" | Never "verified genuine" | Project owner (user) | 2026-11-30 | m8.policy.b1-b5-defaults |
| B-3 | A. All four rules route to MANUAL_REVIEW | No rejection based on these rules; mapping removed from the engine | Project owner (user) | 2026-11-30 | m8.policy.b1-b5-defaults |
| B-4 | A. Four confirmations and fresh validation; no module required | Inconclusive, errored, stale or missing evidence and the other gates still block APPROVE | Project owner (user) | 2026-11-30 | m8.policy.b1-b5-defaults |
| B-5 | A. No: soft evidence never rejects | Indicators route to MANUAL_REVIEW only under the deterministic rules; no score or probability | Project owner (user) | 2026-11-30 | m8.policy.b1-b5-defaults |
Not part of this approval: B-6 to B-15, switching `approval-policy-confirmed` on, enabling the decision engine, enabling any M5, M6 or M7 module or policy flag, and M9 or M10.

## 10. How the approved decisions are implemented
See `docs/M8-RISK-DECISION-DESIGN.md` section 17 for the exact implementation of each decision.

## 11. Project-owner defaults for B-6, B-8, B-9, B-11 and B-12
**Approved by project owner - 2026-11-30.** These are project-owner decisions for the project implementation. They are **not** formal MassMutual stakeholder policy approvals. The B-1 to B-5 record in section 9 is unchanged.
| ID | Decision (exact question from the M8 design, section 12) | Project-owner default | Status | Conditions, limits and what stays pending | Implementation state today |
|---|---|---|---|---|---|
| B-6 | Whether several WEAK indicators may escalate, and the count/independence rule | Keep weak-indicator aggregation disabled | Approved by project owner - 2026-11-30 | A weak indicator alone, or several together, does not route a cheque; only MODERATE-or-stronger indicators and the M6 band route it (approved B-5 rules). No count or independence rule is defined. | Already the behaviour: no aggregation exists in the engine. No change needed. |
| B-8 | Review queue priorities and service-level targets for HIGH_CONCERN vs ELEVATED_CONCERN | Display concern labels only | Approved by project owner - 2026-11-30 | No queue ordering, service-level targets or alerts are defined by this decision. Any such targets need a separate decision by MassMutual operations. | Already the behaviour: the recommendation panel shows the label only. Queues belong to M9, which is not started. |
| B-9 | Override rules: who may override a recommendation, mandatory reason, second approval | Every override must record a mandatory reason and the reviewer ID | Approved by project owner - 2026-11-30 (reason and reviewer ID only) | **The second-approval requirement remains undecided and requires formal MassMutual approval.** Who may override, and for which recommendations, is not decided here beyond the reason and reviewer ID. | Not implemented in M8. Override recording belongs to M9 (human decisions and audit); M8 is recommendation only (B-1). |
| B-11 | Enabling M6/M7 modules (needs evaluation evidence and explicit approval) and the evidence standard required | Keep all M6 and M7 fraud modules disabled | Approved by project owner - 2026-11-30 (keep disabled) | **The evidence standard, and any future activation of a module, require formal MassMutual approval.** Nothing in this decision enables, evaluates or schedules any module. | Already the behaviour: all five module flags are false. No change needed. |
| B-12 | Whether M8 may trigger missing M5/M6 runs, or only report them as gaps | M8 reports missing or stale M5, M6 and M7 analysis only; it never triggers those analyses automatically | Approved by project owner - 2026-11-30 | Applies to M5 validation, M6 fraud analysis and the M7 anomaly module alike. A missing or stale analysis is shown as a gap and routes the cheque to manual review; a person must re-run it. | Already the behaviour: the decision package does not call any analysis service (a test enforces it). |

## 12. Unresolved decisions and the pending formal MassMutual decisions
These stay **unresolved**. No default is approved for them, and the engine and panel keep the conservative behaviour already built.
| ID | Question | Why it is pending | Pending with |
|---|---|---|---|
| B-7 | Amount materiality (extra scrutiny above an amount), if any | Needs a business figure; no data supports a number | MassMutual |
| B-9 (second approval only) | Whether an override needs a second approver, and for which overrides | Business control decision | MassMutual |
| B-10 | Separation of duties between uploader, confirmer and final reviewer (including the ADMIN role) | Business and security control decision | MassMutual |
| B-11 (evidence standard and activation) | What evaluation evidence is required before any M6 or M7 module may be enabled, and approval of any activation | Needs evaluation data and a formal standard | MassMutual |
| B-13 | Retention and encryption requirements for decision records and reasons | Compliance and IT security requirement; production encryption is a prerequisite | MassMutual |
| B-14 | Regulatory expectations on explainability, adverse-action wording and complaint handling | Compliance requirement | MassMutual |
| B-15 | What the customer or operator may be told, and when | Policy on disclosure | MassMutual |
Also not decided: switching `approval-policy-confirmed` on, enabling the decision engine, enabling any M5, M6 or M7 module or policy flag, and M9 or M10.

## 13. Complete decision record, B-1 to B-15 (as of 2026-11-30)
| ID | Subject | State | Basis |
|---|---|---|---|
| B-1 | Recommendation only | Approved by project owner - 2026-11-30 | Section 9 |
| B-2 | Meaning of APPROVE | Approved by project owner - 2026-11-30 | Section 9 |
| B-3 | Critical rule failures route to MANUAL_REVIEW | Approved by project owner - 2026-11-30 | Section 9 |
| B-4 | Evidence required for APPROVE | Approved by project owner - 2026-11-30 | Section 9 |
| B-5 | Soft evidence never rejects | Approved by project owner - 2026-11-30 | Section 9 |
| B-6 | Weak-indicator aggregation | Approved by project owner - 2026-11-30 (disabled) | Section 11 |
| B-7 | Amount materiality | UNRESOLVED, pending MassMutual | Section 12 |
| B-8 | Queue priorities and service levels | Approved by project owner - 2026-11-30 (display labels only) | Section 11 |
| B-9 | Override rules | Reason and reviewer ID: approved by project owner - 2026-11-30. Second approval: UNRESOLVED, pending MassMutual | Sections 11 and 12 |
| B-10 | Separation of duties | UNRESOLVED, pending MassMutual | Section 12 |
| B-11 | Enabling M6/M7 modules | Keep disabled: approved by project owner - 2026-11-30. Evidence standard and activation: UNRESOLVED, pending MassMutual | Sections 11 and 12 |
| B-12 | Triggering missing analyses | Approved by project owner - 2026-11-30 (report only) | Section 11 |
| B-13 | Retention and encryption | UNRESOLVED, pending MassMutual | Section 12 |
| B-14 | Regulatory explainability and wording | UNRESOLVED, pending MassMutual | Section 12 |
| B-15 | What operators and customers may be told | UNRESOLVED, pending MassMutual | Section 12 |
No decision in this document has been formally approved by MassMutual stakeholders.

