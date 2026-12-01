# MassMutual Cheque System

AI-powered cheque scanning, validation and fraud detection platform. Accepts cheque images (JPEG/PNG/PDF), extracts fields via OCR, validates against banking records, detects fraud signals (duplicates, tampering, signature mismatch, transaction anomalies), computes an explainable risk score, and routes each cheque to Approve / Manual Review / Reject.

**Status: M1 — Authentication & Role Management foundation complete.** Login, JWT auth, role-based access, the full database schema, and the dashboard shell are implemented and tested. OCR, fraud detection and the review workflow are **not** implemented yet — see `docs/development-roadmap.md` for what's next (M2: Cheque Upload & Image Preprocessing).

## Architecture at a Glance

Three services, one source of truth for decisions:

- **`frontend/`** — React + TypeScript + Vite + Tailwind CSS dashboard.
- **`backend/`** — Java + Spring Boot orchestrator. Owns auth, persistence, validation, and the final Approve/Manual Review/Reject decision.
- **`ai-service/`** — Python + FastAPI. Stateless OCR, image preprocessing (OpenCV), and fraud-signal analysis. Returns scores and findings; never decides the outcome itself.
- **`database/`** — PostgreSQL schema migrations and synthetic seed data.
- **`docker/`** — Docker Compose wiring for all services.

Full design detail lives in `docs/`:

| Doc | Contents |
|---|---|
| [`docs/architecture.md`](docs/architecture.md) | System diagrams, component responsibilities, workflow, fraud strategy, error handling, security |
| [`docs/database-design.md`](docs/database-design.md) | PostgreSQL schema, ERD, indexing |
| [`docs/api-design.md`](docs/api-design.md) | REST contracts: frontend↔backend and backend↔AI service |
| [`docs/development-roadmap.md`](docs/development-roadmap.md) | Milestones M1–M10, dependencies, and what's actually done vs. pending |
| [`docs/technical-decisions.md`](docs/technical-decisions.md) | Dependency versions, rationale, risks — **§0 records real corrections found while implementing M1** |
| [`docs/design-system.md`](docs/design-system.md) | **Mandatory** blue-and-white enterprise UI design system — color tokens, typography, spacing, components |

## Project Structure

```
MassMutual-Cheque-System/
├── docs/                  design documents (read these first)
├── frontend/              React + TS + Vite + Tailwind - login, dashboard shell, component library
├── backend/               Spring Boot - auth, JWT, RBAC, full schema via Flyway
├── ai-service/            FastAPI - health check, error envelope, OCR/fraud schemas (no engine yet)
├── database/
│   ├── migrations/        V1__init_schema.sql - full 8-table schema per database-design.md
│   └── seed/              V2__seed_dev_data.sql - synthetic users + accounts (dev/test profile only)
└── docker/                docker-compose.yml + .env.example (see Known Limitations - not executed here)
```

## Engineering Rules (non-negotiable)

- No real banking customer data — synthetic records only.
- No hardcoded credentials, API keys, or secrets — environment variables / Docker secrets only.
- OCR confidence and fraud probability are tracked and reported separately, never merged.
- Low image quality is never treated as fraud evidence by itself; signature similarity is never treated as sole proof of forgery.
- Critical business-validation failures (closed account, cheque not found) are hard-gated separately from the numeric risk score.
- Every decision is stored with its evidence and is traceable via the audit log.
- Every frontend module must follow the mandatory blue-and-white enterprise design system in [`docs/design-system.md`](docs/design-system.md) — no exceptions.

## Prerequisites

| Tool | Version used to build/test this milestone | Notes |
|---|---|---|
| Node.js | 24 (installed); 20 LTS is what's pinned in `package.json`/Dockerfile | Either works for `npm install` |
| Java | 25 (installed); backend compiles at `--release 17` | `JAVA_HOME` must point at a JDK 17+ |
| Maven | 3.10.x | Or use a wrapper if you add one |
| Python | 3.11 recommended (Docker image uses it); 3.14 was used for local M1 testing | 3.11 matters once M2+ adds OpenCV/Tesseract |
| Docker & Docker Compose | Not available in the environment this milestone was built in | See Known Limitations — the Compose file is written and YAML-validated but **not executed** |
| PostgreSQL | 16 (via Docker in the intended setup) | Not available in the build environment either — see Known Limitations |

## Installation

```bash
# Frontend
cd frontend
npm install

# Backend — no install step; Maven resolves dependencies on first build
cd backend
mvn -q compile

# AI service
cd ai-service
python -m venv .venv
source .venv/Scripts/activate   # Windows Git Bash; use .venv/bin/activate on macOS/Linux
pip install -r requirements.txt
```

## Environment Setup

Every service has an `.env.example` documenting its required variables. Copy it to `.env` (gitignored) and fill in real values — **never commit a real `.env`**.

- `frontend/.env.example` → `VITE_API_BASE_URL`
- `backend/.env.example` → `JWT_SECRET` (required, generate with `openssl rand -base64 32`), `DB_URL`/`DB_USERNAME`/`DB_PASSWORD`, `FRONTEND_ORIGIN`, etc.
- `ai-service/.env.example` → `INTERNAL_API_KEY` (must match the backend's value once M2 wires the two together)
- `docker/.env.example` → `POSTGRES_PASSWORD`, `JWT_SECRET`, `INTERNAL_API_KEY` (read automatically by `docker compose` from `docker/.env`)

The backend **fails fast on startup** if `JWT_SECRET` isn't set — this is intentional (never a hardcoded fallback secret).

## How to Start Each Service

**Intended way (once Docker is available):**
```bash
cd docker
cp .env.example .env   # fill in real values first
docker compose up --build
```
This has not been run in this milestone's build environment (no Docker installed there) — see Known Limitations. The Compose file, both Dockerfiles, and the nginx config are written and reviewed but unexecuted.

**Frontend (verified working):**
```bash
cd frontend
npm run dev     # http://localhost:5173
```

**Backend (verified working against a real PostgreSQL would use these exact commands):**
```bash
cd backend
# export JWT_SECRET, DB_URL, DB_USERNAME, DB_PASSWORD (see backend/.env.example)
export SPRING_PROFILES_ACTIVE=dev   # loads synthetic seed data
mvn spring-boot:run     # http://localhost:8080
```
Login with any seeded demo user once a real Postgres is connected: `admin.demo@massmutual.test` / `operator.demo@massmutual.test` / `reviewer.demo@massmutual.test`, password `Massmutual@123` for all three (`database/seed/V2__seed_dev_data.sql`).

**AI service (verified working):**
```bash
cd ai-service
source .venv/Scripts/activate
export INTERNAL_API_KEY=some-local-dev-value
uvicorn app.main:app --reload --port 8000     # http://localhost:8000/ai/v1/health
```

## How to Run Tests

```bash
# Frontend — 5 tests (Vitest + React Testing Library)
cd frontend && npm run test

# Backend — 10 tests (JUnit 5 + Mockito + MockMvc, against H2 - see Known Limitations)
cd backend && mvn test

# AI service — 6 tests (Pytest + FastAPI TestClient)
cd ai-service && source .venv/Scripts/activate && python -m pytest
```

All of the above were actually executed while building this milestone and passed (15 backend+AI tests, 5 frontend tests — 20 total). Nothing here is a claimed-but-unverified result.

## Known Limitations (read before assuming anything beyond this works)

- **No Docker in the build environment.** `docker/docker-compose.yml` and all three `Dockerfile`s are written, reviewed against `docs/architecture.md`'s deployment topology, and YAML-syntax-validated — but **never actually built or run**. Do this first when Docker is available: `cd docker && docker compose up --build`.
- **No local PostgreSQL either.** The Flyway migration (`database/migrations/V1__init_schema.sql`, full 8-table schema) and seed data (`database/seed/V2__seed_dev_data.sql`) are reviewed by hand against `docs/database-design.md` but have never run against a real PostgreSQL. Backend JUnit tests run against H2 instead (schema generated from the `User` JPA entity only, not the Flyway SQL) — see `backend/src/test/resources/application.yml` for exactly what that does and doesn't cover.
- **The backend and AI service have never talked to each other.** M1 has no feature that needs them to yet (OCR/fraud calls start at M2/M3/M6/M7). The AI service's internal-API-key auth dependency is unit-tested in isolation, not through a real cross-service HTTP call.
- **Manual end-to-end verification used H2, not Postgres.** To prove the real compiled backend (not just in-process MockMvc tests) actually serves HTTP, issues JWTs, and enforces CORS/RBAC correctly, it was run once with H2 standing in for Postgres (Flyway disabled, Hibernate `ddl-auto=create` for that run only — not part of the committed config). Health check, 401/403 responses, and CORS preflight were confirmed over real HTTP this way; the login *success* path for that run wasn't re-verified live since no seed data was loaded (Flyway was off) — the success path **is** covered by the MockMvc integration tests, which do load real seeded users into H2 and get real JWTs back.
- **No real users, bank accounts, or cheques beyond the three synthetic demo users and three synthetic accounts in `V2__seed_dev_data.sql`.**
- **Frontend has no screenshot in this report** — verified instead via a passing production build, a passing test suite, and the dev server actually serving the module graph over HTTP. Run `npm run dev` and open `http://localhost:5173` to see it.
- **Dependency versions drifted from `docs/technical-decisions.md`'s original pins** (Spring Boot 3.2→4.2, FastAPI/Pydantic to current, Node/Java/Python host versions). Every drift is recorded with a reason in `docs/technical-decisions.md` §0 — nothing was silently swapped.

## Development Process

Built milestone by milestone per `docs/development-roadmap.md` — no milestone starts before the previous one is functionally complete and tested.
