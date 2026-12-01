# M9 manual review: functionality review (2026-12-01)

| Brief requirement | Backend | Frontend | Status |
|---|---|---|---|
| Review queue (PENDING / IN_REVIEW / COMPLETED), mine filter, suggestions | `GET cases`, `GET suggested` | Queue tabs, "only mine", Suggested tab | COMPLETED (tested) |
| Cheque image preview | `imageEndpoint` in detail; existing image API | `CaseImage` (PDF shows a message) | COMPLETED (not viewed in a browser) |
| Extracted-field comparison, raw OCR per engine | detail aggregates OCR, Dual-OCR (v5/v6 separate), enhancement | table: standard / dual v5 / dual v6 / operator-confirmed | COMPLETED; Tesseract and enhancement candidates only summarised |
| YOLO overlays | `fieldDetection` section | SVG boxes over the image + per-class states | IMPLEMENTED_NOT_TESTED with a real model (no model exists; tested with fake data) |
| Operator-confirmed values | `confirmations` section | column in the table | COMPLETED |
| Validation, risk/anomaly explanations | `validation`, `fraud`, `decision` sections | summary lines; rule list | COMPLETED (summary level; full panels remain on the Fraud/Validation pages) |
| History and audit trail | append-only `manual_review_events` + `audit_logs` | History list | COMPLETED |
| Assignment | claim / release / admin **assign** (added in this phase) | claim, release, admin assign box | COMPLETED (tested) |
| Disputed / unresolved fields | dispute, resolve, `UNRESOLVED_DISPUTED` outcome | dispute form, resolve buttons | COMPLETED |
| Stale validation never treated as fresh | `freshness()`; no-concern refused | banner + disabled option | COMPLETED (tested) |
| No automatic payment/rejection | no such endpoint or field | none | COMPLETED (tested) |
| Every action authenticated and audited | `@PreAuthorize`, audit rows without values | | COMPLETED |
| Operator absence confirmation | `FieldDetectService` | `FieldDetectionPanel` (added; hidden while flag off) | COMPLETED (tested with fakes) |

## Remaining M9 gaps
1. **V13 is not applied** to the live database. It was verified on a throwaway database copy on 2026-12-01 (tables, check constraints, one-open-case index, completed/in-review rules all behave); the scratch database was dropped. Applying it is a deployment step.
2. **Not run in a browser** and not deployed: the backend/frontend images were not rebuilt (instruction).
3. A **`decision stale` blocker test** with M8 enabled is missing (see M8 audit gap 6).
4. **Operator "my referrals" view** does not exist: operators can refer but cannot see the outcome (reviewers/admins only by design; revisit with the business).
5. **Retention / export** of review history and the evidence snapshot is undefined (policy decision).
6. **Authorisation scope per cheque** is role-based only (matches the rest of the system).
7. Dispute resolutions `ACCEPTED_AS_UNREADABLE` and `ESCALATED` unblock a no-concern outcome the same as `RESOLVED_BY_CONFIRMATION`; the business may want `ACCEPTED_AS_UNREADABLE` to block it. Open question.
