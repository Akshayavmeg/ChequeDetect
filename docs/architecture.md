# System Architecture

## 1. Overview

The MassMutual Cheque System is a three-service platform that scans, OCRs, validates and risk-scores cheque images, then presents results on a banking dashboard. The Java Spring Boot backend is the single source of truth for business decisions; the Python FastAPI service is a stateless analysis engine it calls.

```
Operator/Reviewer ──> React Frontend ──> Spring Boot Backend ──> FastAPI AI Service
                                              │                        │
                                              ▼                        ▼
                                        PostgreSQL              (stateless: OpenCV,
                                     (all persisted state)       OCR engine, sklearn)
```

## 2. High-Level Architecture Diagram

```mermaid
flowchart LR
    subgraph Client
        UI[React + TypeScript\nDashboard]
    end

    subgraph Backend["Spring Boot Backend (Orchestrator)"]
        API[REST API Layer]
        SEC[Spring Security\nJWT Auth]
        SVC[Business Services\nValidation / Risk / Decision]
        REPO[Spring Data JPA]
    end

    subgraph AI["FastAPI AI Service (Stateless Analysis)"]
        OCR[OCR Extraction\nTesseract/PaddleOCR]
        CV[Image Preprocessing\nOpenCV]
        FRAUD[Fraud Analysis\nTampering / Signature / Anomaly]
    end

    DB[(PostgreSQL)]

    UI -- HTTPS/JSON --> API
    API --> SEC --> SVC
    SVC -- REST/JSON --> OCR
    SVC -- REST/JSON --> CV
    SVC -- REST/JSON --> FRAUD
    SVC --> REPO --> DB
```

## 3. Component Responsibilities

### 3.1 React Frontend
- Cheque upload UI (drag-drop, camera capture for JPEG/PNG/PDF).
- Dashboard: queue of pending cheques, filters by status/risk band.
- Manual review workspace: side-by-side cheque image + extracted fields + risk explanation.
- Audit log viewer, reporting/export views.
- Holds **no business logic** — it renders what the backend returns and submits reviewer decisions back to it.
- Must follow the mandatory blue-and-white enterprise design system defined in `design-system.md` (color tokens, typography, spacing, buttons, cards, tables, badges, forms) — no module defines its own styling.

### 3.2 Spring Boot Backend (Orchestrator)
- Owns authentication, authorization and all persisted state.
- Receives cheque uploads, stores the image, and drives the processing pipeline.
- Calls the AI service for OCR and fraud analysis; the backend **never trusts AI output blindly** — it treats OCR confidence and fraud findings as inputs to its own decision logic.
- Performs banking-record validation (M4) and duplicate detection against persisted data (M5), because both require database state the stateless AI service does not have.
- Computes the final composite risk score and decision (Approve / Manual Review / Reject) in M8.
- Writes audit log entries for every state-changing action.
- Exposes the only API surface the frontend talks to — the AI service is never called directly by the browser.

### 3.3 FastAPI AI Service (Stateless Analysis Engine)
- Stateless: no database connection, no persisted session. Every call takes an image (+ optional metadata) and returns a structured result.
- M2/M3: image preprocessing (deskew, denoise, contrast normalization) and OCR field extraction with per-field confidence scores.
- M6: tampering detection (copy-move/splicing cues via OpenCV), signature region extraction and similarity scoring against a reference signature image.
- M7: statistical/ML anomaly scoring on transaction features it is handed (amount, payee pattern, historical stats passed in by the backend) — it does not query the database itself.
- Returns raw findings and confidence numbers; it does **not** decide Approve/Reject. That line is deliberate so fraud logic is auditable in one place (the backend).

### 3.4 PostgreSQL
- Single relational store for users, synthetic bank accounts, cheques, OCR extractions, fraud findings, risk scores, manual reviews and audit logs. See `database-design.md`.

## 4. Service Communication

| From | To | Protocol | Notes |
|---|---|---|---|
| React | Spring Boot | HTTPS + JSON, multipart for uploads | JWT bearer token after login |
| Spring Boot | FastAPI | HTTPS + JSON, multipart for image payloads | Internal network only, service-to-service API key header, not exposed to internet |
| Spring Boot | PostgreSQL | JDBC (Spring Data JPA) | Connection pooled (HikariCP) |

The AI service is deployed on an internal-only Docker network alias (`ai-service`); only the backend container can reach it. This keeps the attack surface and the "who can call OCR/fraud analysis" question answerable in one place (see `technical-decisions.md` §Security).

## 5. End-to-End Processing Workflow

```mermaid
sequenceDiagram
    participant U as Operator (React)
    participant B as Spring Boot Backend
    participant A as FastAPI AI Service
    participant DB as PostgreSQL

    U->>B: POST /api/v1/cheques (image)
    B->>DB: INSERT cheque (status=UPLOADED)
    B->>A: POST /ai/v1/ocr/extract (preprocess + OCR in one call)
    A-->>B: extracted fields + confidence + imageHash
    B->>DB: INSERT ocr_extraction
    B->>DB: Validate against bank_accounts (M4)
    B->>DB: Duplicate check (hash + account/cheque#/amount) (M5)
    B->>DB: Fetch account's historical amounts (M7 context)
    B->>A: POST /ai/v1/fraud/analyze (tampering + signature + anomaly)
    A-->>B: fraud findings + scores
    B->>DB: INSERT fraud_analysis
    B->>B: Compute composite risk score (M8)
    B->>DB: INSERT risk_score + decision
    B->>DB: INSERT audit_log
    B-->>U: cheque status + decision + evidence
    alt decision = MANUAL_REVIEW
        U->>B: POST /api/v1/cheques/{id}/manual-review
        B->>DB: INSERT manual_review + audit_log
    end
```

## 6. Fraud Detection Strategy

Fraud signals are gathered independently and combined transparently, never collapsed into an opaque "fraud yes/no":

1. **Duplicate detection (M5)** — exact match on (account_number, cheque_number, amount) and perceptual image hash for near-duplicate images (same cheque rescanned or reused). This is a hard rule, not a probabilistic score.
2. **Image tampering (M6)** — OpenCV-based checks (noise inconsistency, copy-move artifacts, edge/font inconsistency around amount/payee fields). Produces a `tampering_score` (0–1) and a list of specific findings (e.g., "font discontinuity near amount field"), not a verdict.
3. **Signature analysis (M6)** — extracts the signature region and computes similarity against the account's reference signature. Produces a `signature_similarity_score`. **Per engineering rule, this alone never establishes forgery** — it is one input among several, always surfaced with its own confidence.
4. **Transaction anomaly detection (M7)** — rules + lightweight ML (e.g., isolation forest / z-score on amount vs. account history) comparing the cheque to the account's historical pattern (typical amount range, frequency, payee list). Produces an `anomaly_score` plus the specific rule(s) triggered.
5. **Risk scoring (M8)** — the backend combines OCR confidence, validation results, duplicate flags, tampering score, signature score and anomaly score into a weighted, explainable composite score. **Critical validation failures (e.g., account does not exist, cheque already cleared) are hard-gated and bypass the numeric score entirely** — they force REJECT or MANUAL_REVIEW regardless of how "low risk" the numeric score looks, per the engineering rules.

Every score stored alongside the specific evidence that produced it (JSONB `findings`/`decision_reasons`), so a reviewer or auditor can see *why*, not just *what*.

## 7. Error Handling Strategy

- **AI service unavailable/timeout**: backend marks the cheque `PROCESSING_FAILED`, logs the error, and routes it to Manual Review rather than silently approving — never fail open.
- **OCR low confidence**: surfaced as a distinct `ocr_confidence_score`, separate from fraud probability. Low confidence alone routes to Manual Review for human field verification; it is never interpreted as fraud evidence.
- **Validation failures** (bad routing number, closed account, insufficient funds flag): returned as structured error codes distinguishable from transient errors (HTTP 422 business-rule failure vs. 503 dependency failure vs. 500 unexpected).
- **Upload validation**: file type/size/corruption checked at the API boundary before any processing begins; rejected uploads never reach the AI service.
- All exceptions are mapped to a consistent JSON error envelope (see `api-design.md` §Error Format) — no stack traces or internal details leak to the client.

## 8. Security Considerations

- Spring Security + JWT for stateless API auth; role-based access control (ADMIN, REVIEWER, OPERATOR) enforced at the controller/method level (M1).
- No real banking data: all `bank_accounts` rows are synthetic, seeded for development.
- No secrets in source: DB credentials, JWT signing key and inter-service API key are read from environment variables / Docker secrets, never committed (see `.env.example` pattern in README).
- Cheque images stored outside the web root; access is mediated by the backend, which checks the requester's role before streaming a file.
- All state-changing endpoints write an audit log entry including actor, action, before/after values and timestamp — audit logs are append-only (no update/delete endpoint).
- Internal service-to-service calls (backend → AI service) use a shared API key header and are not reachable from outside the Docker network.

## 9. Deployment Topology (Docker Compose)

```mermaid
flowchart TB
    subgraph "Docker Network: cheque-net"
        FE[frontend container\nnginx serving Vite build]
        BE[backend container\nSpring Boot :8080]
        AI[ai-service container\nFastAPI :8000]
        PG[(postgres container\n:5432)]
    end
    Browser -->|:80/:443| FE
    FE -->|/api proxy| BE
    BE --> AI
    BE --> PG
```

Only the frontend's port is published to the host; `backend`, `ai-service` and `postgres` are reachable only on the internal Docker network.
