# Development Roadmap

Work proceeds milestone by milestone. Each milestone must be functionally complete and tested before the next begins. Milestone numbers below match the functional modules (M1–M10) defined in the project brief.

## M0 — Project Foundation (current)
- Architecture, database design, API contracts, folder structure, roadmap, technical decisions, design system (this document set).
- No application code yet — frontend included, no exceptions, starting with M1's login screen.
- **Exit criteria**: docs reviewed for consistency; folder structure in place; **explicit user approval of this review** — no implementation work (frontend or backend) begins until that approval is given.
- *Not one of the ten functional modules — a one-time bootstrap step before M1 starts. Referred to as "M1: Project Foundation" in the original project brief; renumbered to M0 here only so it doesn't collide with the brief's functional module M1 (Authentication).*

## M1 — Authentication & Role Management (foundation complete; full feature set lands incrementally)

**Done:**
- Backend: Spring Boot 4.2 project (see `technical-decisions.md` §0 for why not 3.2.x), JWT
  login (`POST /api/v1/auth/login`), `GET /api/v1/auth/me`, role-gated `GET /api/v1/admin/ping`
  proving `@PreAuthorize` RBAC end to end, centralized JSON error envelope matching
  `api-design.md` exactly, CORS configured for the frontend origin, Spring Data JPA + the full
  8-table schema via Flyway (`database/migrations/V1__init_schema.sql`), synthetic dev seed
  data (`database/seed/V2__seed_dev_data.sql`), 10 passing JUnit tests (unit + full-stack
  MockMvc integration).
- Frontend: React + TS + Vite + Tailwind scaffold with the `design-system.md` tokens wired into
  `tailwind.config.js`; login screen (email/password, show/hide, remember me, validation,
  loading/error states); dashboard shell (sidebar, header, breadcrumbs, user menu,
  notifications); the reusable component library (Button, Card, Badge, Input, FormField,
  Table, Sidebar, Header, Modal, LoadingState, EmptyState); role-based route guarding and
  nav-item filtering; 5 passing Vitest tests; production build verified.
- AI service: FastAPI skeleton, `GET /ai/v1/health` (honestly reports no OCR engine configured
  yet, per the "don't fabricate" rule), shared JSON error envelope, OCR/fraud Pydantic schemas
  ready for M3/M6/M7 to implement against, internal API-key dependency (unit-tested), 6 passing
  Pytest tests.
- Database: full schema + synthetic seed data (see above) — reviewed by hand against
  `database-design.md`; **not yet run against a live PostgreSQL** (no Docker/Postgres in the
  implementation environment — see the M1 final report's "Known Limitations").
- Docker: `Dockerfile` for all three services + `docker/docker-compose.yml`, env-var driven,
  healthchecks on every container, only the frontend's port published — **written and
  YAML-validated, not executed** (no Docker available in the implementation environment).

**Deferred to later milestones (per this brief's own instruction not to build them yet):**
- Role-permission matrix beyond the three endpoints above (full upload/review/admin screens
  arrive with M2/M9).
- A real user-management UI/API (ADMIN "manage users" — M9 or later).
- Running the actual Docker stack and the Flyway migration against real PostgreSQL — needs an
  environment with Docker installed; everything is in place to do this immediately once one is
  available.

- **Depends on**: M0 schema + API contracts + `design-system.md` tokens.
- Built first because every later endpoint (upload, review, audit query) requires an authenticated, role-checked actor.

## M2 — Cheque Upload & Image Preprocessing
- Backend: upload endpoint, file validation (type/size/corruption), storage, `cheques` row creation.
- AI service: preprocessing endpoint (deskew, denoise, contrast normalization) using OpenCV.
- Frontend: upload UI (drag-drop + camera), upload progress/status.
- **Depends on**: M1 (upload must be attributed to an authenticated user).

## M3 — OCR & Field Extraction
- AI service: OCR integration (Tesseract or PaddleOCR — pick one per `technical-decisions.md`), field parsing (payee, amount numeric/words, date, account/routing/cheque number), per-field confidence.
- Backend: `ocr_extractions` persistence, call orchestration with timeout/retry.
- **Depends on**: M2 (needs a stored, preprocessed image).

## M4 — Banking Record Validation
- Backend: validate extracted account/routing number against `bank_accounts`; check account status (active/closed/frozen); amount-in-words vs. amount-numeric cross-check.
- Synthetic seed data for `bank_accounts`.
- **Depends on**: M3 (needs extracted fields).

## M5 — Duplicate Cheque Detection
- Backend: exact-match check `(account_id, cheque_number, amount)`; near-duplicate check via `image_hash`.
- **Depends on**: M2 (image hash computed at preprocessing) + M4 (needs resolved account).

## M6 — Image Tampering & Signature Analysis
- AI service: tampering detection (OpenCV), signature region extraction + similarity scoring against `reference_signature_path`.
- Backend: `fraud_analyses` persistence.
- **Depends on**: M2 (preprocessed image) + M4 (reference signature lookup via account).

## M7 — Transaction Anomaly Detection
- Backend: assembles historical transaction context (recent amounts/payees for the account) and passes it to the AI service.
- AI service: anomaly scoring (rules + lightweight sklearn model, e.g., z-score / isolation forest).
- **Depends on**: M4 (account resolved), persisted cheque history accumulating from earlier milestones.

## M8 — Risk Scoring & Decision Workflow
- Backend: composite risk score combining OCR confidence, validation, duplicate flags, tampering, signature, anomaly scores; hard gate for critical validation failures; Approve/Manual Review/Reject classification with stored reasons.
- **Depends on**: M3–M7 all contributing inputs.

## M9 — Dashboard, Manual Investigation & Reporting
- Frontend: review queue, cheque detail/evidence view, manual decision submission, stats dashboard.
- Backend: manual review endpoint, dashboard stats endpoint.
- **Depends on**: M8 (needs decisions/risk scores to display and review).

## M10 — Audit Logging
- Backend: audit log writes wired into every state-changing action **starting at M1**, not deferred to the end — each milestone from M1 onward adds its own log entries as it ships (login, upload, review decisions, etc. are all audited from day one).
- M10 as a dedicated milestone covers the audit **query/report UI and retention policy**, not the first log write — by the time M10 starts, `audit_logs` already has real data from M1–M9.
- **Depends on**: incrementally on every prior milestone.

## Cross-Cutting (woven through M1–M9, not separate milestones)
- Automated tests (JUnit/Pytest/Playwright) are written alongside each milestone, not deferred.
- Docker Compose wiring is validated at the end of each milestone (service must run in the compose stack, not just locally).
- Every frontend screen, starting with M1's login screen, is mandatory-compliant with `design-system.md` (blue-and-white enterprise palette, shared component library) — no exceptions, no module-specific styling.

## Sequencing Rationale

Auth (M1) comes first because every other endpoint needs an authenticated, role-checked caller. OCR (M3) must precede validation (M4) and duplicate detection (M5) because both need extracted fields. Tampering/signature (M6) and anomaly detection (M7) can be developed in parallel once M4 exists, since both only need a resolved account. Risk scoring (M8) is deliberately last among the analysis milestones because it consumes outputs from all of them. Dashboard (M9) comes after M8 because there is nothing meaningful to review before a decision exists. Audit logging (M10) is implemented incrementally from M1, with the dedicated M10 milestone only covering query/reporting.

---
**Numbering note (2026-11-28):** the delivered M4 was OCR integration. Banking-record validation and duplicate detection (listed above as M4 and M5) were delivered together as **M5 - Validation Engine** (see `docs/M5-VALIDATION-ENGINE-DESIGN.md`). Fraud detection remains M6/M7.

**M6 status note (2026-11-29):** M6 delivered the evidence register (tiers, review-priority band) with four disabled-by-default modules: image-integrity facts and one experimental pixel indicator, deterministic duplicate facts imported from M5, non-amount patterns, and signature-region location/quality only. Near-duplicate detection, signature comparison, amount statistics (M7) and the composite decision (M8) are not part of M6.

**M7 status note (2026-11-29):** M7 (amount and transaction anomalies) is implemented: AMOUNT operator confirmation (V9), the ANOMALY module in the M6 evidence register (V10), four deterministic detectors (amount outlier, step change, frequency burst, new payee) over this system's own operator-confirmed same-account records, and a section in the fraud evidence panel. The module is disabled by default and unevaluated; thresholds are unvalidated assumptions. See `docs/M7-ANOMALY-DETECTORS.md`. M8 (composite risk and decision) is not started.


**M8 status note (2026-11-30):** M8 is implemented as a rules-based decision-support layer, not a numeric composite score: `decision` package (pure engine), V11 `decision_runs`, four endpoints, a recommendation panel for ADMIN/REVIEWER. It ships disabled; with the shipped policy every cheque routes to MANUAL_REVIEW because no approval or rejection policy is confirmed (business decisions B-1 to B-15 are open). M9 and M10 are not started. See `docs/M8-RISK-DECISION-DESIGN.md` (implementation notes).

**M8 update (2026-11-30):** business decisions B-1 to B-5 were approved at their proposed defaults (recommendation only; APPROVE means "No concern identified under the configured checks"; critical rule failures route to MANUAL_REVIEW and no rejection recommendation exists; fresh validation and all four confirmations required, no fraud module mandatory; soft evidence never rejects). B-6 to B-15 remain open. The engine is still disabled. See `docs/M8-RISK-DECISION-DESIGN.md` section 17.
