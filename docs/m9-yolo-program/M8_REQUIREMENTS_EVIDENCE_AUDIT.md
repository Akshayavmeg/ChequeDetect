# M8 requirements-to-evidence audit (2026-12-01)

Scope: `backend/.../decision/*` (651 lines), its tests (`decision/*Test.java`), `application.yml` `app.decision`, `docs/M8-RISK-DECISION-DESIGN.md`, `docs/M8-BUSINESS-DECISIONS-B1-B5-REVIEW.md`. No M8 code or threshold was changed by this audit. Evidence = a test that passed in the full backend run (550 tests, 0 failures).

## Policy status: B1-B5 are project-owner defaults, NOT MassMutual-approved policy
The B1-B5 decisions were approved at their proposed defaults **by the project owner for the project implementation** (2026-11-30). They have **not** been approved by MassMutual's business, compliance or risk owners. The shipped configuration says so in code: `policy-version: m8.policy.b1-b5-defaults`, `approval-policy-confirmed: false`, `enabled: false`; B-6 to B-15 remain open. Consequence enforced by tests: with the shipped policy **no input can produce APPROVE or REJECT** (`noInputCombinationCanApproveOrRejectUnderTheShippedPolicy`). Enabling M8, or confirming an approval policy, needs an explicit approval from the company.

## Requirement -> evidence
| # | Requirement (from the brief / B1-B5) | Implementation | Test evidence | Status |
|---|---|---|---|---|
| 1 | Recommendation only; no action on a cheque (B1) | `DecisionService` has no write path to cheque/validation/fraud data | `b1TheDecisionCodeCannotChangeAChequeOrTakeAnyAction`, `b1ComputingARecommendationChangesNothingAboutTheChequeOrUpstreamRuns` | COMPLETED |
| 2 | Explainable factors | every reason has a code, a source and a fixed wording key; stable order; no free text | `everyReasonCarriesACodeASourceAndFixedWordingKey`, `theEngineIsDeterministicAndKeepsReasonsInAStableOrder`, `theVocabularyIsTheDesignedOne` | COMPLETED |
| 3 | No numeric score / probability / confidence | model has none | `theApiShapesAndModelHaveNoScoreProbabilityWeightOrConfidenceFields`, `theApiNeverExposesAScoreProbabilityOrConfidence` | COMPLETED |
| 4 | Critical validation failure -> manual review, never rejection (B3) | rule mapping refused at startup if it names REJECT | `b3EveryCriticalRuleFailureRoutesToManualReviewAndNeverToRejection`, `b3AttemptingToConfigureARejectionIsRefusedAtStartup`, `b3NoCodeInTheDecisionPackageCanProduceARejectionRecommendation` | COMPLETED |
| 5 | Soft evidence cannot reject (B5) | | `b5SoftEvidenceNeverRejectsAndOnlyRoutesToManualReviewThroughTheApprovedRules`, `aLoneWeakIndicatorDoesNotChangeTheRecommendation`, `theM6BandDrivesPriorityAndNeverRejects` | COMPLETED |
| 6 | Fresh validation required | stale/missing/failed/errored M5 run is unusable | `noM5RunRoutesToManualReviewNotAssessable`, `aFailedM5RunIsNotUsable`, `aStaleM5RunIsNotUsable`, `b4RequiredValidationEvidenceThatIsMissingStaleErroredOrInconclusiveBlocksApproval`, `anErroredOrUnrecognisedM5RuleIsFailSafe` | COMPLETED |
| 7 | Four operator confirmations required (B4) | `required-confirmations` = account number, payee, date, amount | `b4AllFourOperatorConfirmationsAreRequired`, `incompleteOrUnreadableConfirmationsBlockApproval` | COMPLETED |
| 8 | Stale detection when inputs change | stored inputs snapshot compared with current | `aNewerConfirmationMakesTheLatestDecisionStale` | COMPLETED |
| 9 | Audit; no values in audit | `DECISION_*` audit rows, ids and codes only; append-only runs | `creationAndEveryViewAreAuditedWithoutValues`, `withNoApprovalPolicySwitchedOnEvenCleanEvidenceGoesToReviewAndTheRunIsAppendOnly` | COMPLETED |
| 10 | Disabled by default | `enabled:false`; compute refused, nothing stored | `theShippedConfigurationDisablesTheEngineAndConfirmsNoPolicy`, `noDeploymentFileEnablesTheEngine`, `whileDisabledComputeIsRefusedNothingIsStoredAndReadsReportNotRun`, `DecisionDisabledIntegrationTest` | COMPLETED |
| 11 | Role limits | operator sees only a neutral status; ADMIN/REVIEWER compute/read | `anOperatorCannotComputeOrReadDecisionDetailButSeesANeutralStatus` | COMPLETED |
| 12 | Approval wording is "no concern identified under the configured checks", never "genuine/verified" | | `b1AndB2EveryResultIsARecommendationWithTheApprovedWording`, `b2TheDecisionCodeAndPanelNeverCallAChequeGenuineOrVerified` | COMPLETED |
| 13 | M8 does not read OCR confidence, start analyses or touch legacy tables | | `theDecisionCodeNeverReadsOcrConfidenceStartsAnalysesOrTouchesLegacyTablesOrIdrbt`, `theMigrationIsAdditiveAndNeverTouchesTheLegacyOrUpstreamTables` | COMPLETED |
| 14 | Fraud/anomaly evidence handling (missing/running/failed/stale never approves; inconclusive blocks approval but does not raise concern) | | `missingRunningFailedStaleOrErroredFraudEvidenceNeverApproves`, `inconclusiveModulesNeitherRaiseNorLowerConcernButBlockApproval`, `b4ACompletedFraudModuleIsNotMandatoryForApproval` | COMPLETED |
| 15 | UI panel | `DecisionPanel` in the Fraud Analysis page | frontend suite (178 passing) | COMPLETED (not viewed in a running browser) |

## Gaps (none require changing M8 rules or thresholds)
1. **Policy not company-approved** (see above). Blocks enabling M8, not the code. Status PENDING_APPROVAL.
2. **B-6 to B-15 open** (design doc section 12), for example explainability/adverse-action duties (B-14), retention, who may override. PENDING_APPROVAL.
3. **Staleness scope:** stale detection covers M5/M6/confirmation inputs. A new Dual-OCR, enhancement or YOLO run does not make an M8 recommendation stale (they do not feed M8). By design; M9 shows its own freshness block.
4. **M8 ships no numeric thresholds**, so there is nothing to tune or approve numerically; the "thresholds" are the rule mapping and required-evidence lists.
5. **No end-to-end test through a real Postgres** (tests use H2). The V12 `decision_runs` migration was applied and checked on the live database earlier; behaviour under the full stack with M8 enabled has not been exercised because M8 is disabled in the running system.
6. **Interaction with M9:** M9 blocks a no-concern outcome when M8 is enabled and its latest recommendation is stale. Covered by `DecisionIntegrationTest.m9RefusesANoConcernOutcomeWhileTheLatestDecisionIsStale` (added 2026-12-01; it also caught and fixed a real M9 rollback-only 500, see M9 doc). CLOSED.

Conclusion: M8 meets the stated requirements as implemented; it is **IMPLEMENTED and tested, disabled, and not company-approved**.
