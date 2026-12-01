# Technical Decisions

## 0. M1 Implementation Corrections (read this first)

M0's version pins were written before any dependency was actually resolved against this
machine. Implementing M1 surfaced real incompatibilities; this section is the record of
what changed and why, so §1 below isn't silently wrong.

- **Spring Boot 3.2.x is no longer offered by start.spring.io** (fully retired from the
  Initializr's version list by the time M1 was built). The installed JDK is 25, which 3.2.x
  predates and risks `Unsupported class file major version` proxy-generation failures on.
  **Corrected to Spring Boot 4.2.0** (the Initializr's current stable default), compiled with
  `--release 17` so the documented Java 17 language level still holds; it runs on JDK 25
  locally and on `eclipse-temurin:17-jre-alpine` in Docker.
- **Spring Boot 4.x ships Jackson 3** (`tools.jackson.*`, a new Maven groupId and package,
  not a drop-in replacement for classic Jackson 2's `com.fasterxml.jackson.*`). Application
  code (`JsonAuthErrorWriter`) uses `tools.jackson.databind.ObjectMapper` to match what Spring
  actually auto-configures. The `jjwt-jackson` library still pulls classic Jackson 2
  internally for its own claim serialization — an isolated, non-conflicting concern, not
  something the application code touches directly.
- **Spring Boot 4.x also restructured starter artifact IDs**
  (`spring-boot-starter-webmvc` instead of `-web`, per-module `-test` starters instead of one
  `spring-boot-starter-test`, `AutoConfigureMockMvc` moved to
  `org.springframework.boot.webmvc.test.autoconfigure`). The `pom.xml` and test imports reflect
  the actual 4.2.0 layout, confirmed by compiling and running the test suite, not guessed.
- **Host tool versions are newer than the §1 pins**: Node 24 (not 20), Java 25 (not 17, see
  above), Python 3.14 (not 3.11). Frontend `package.json` and the backend Maven build target
  the documented versions explicitly regardless of host version (Vite/TS/React pinned in
  `package.json`; Maven compiles at `--release 17`). The AI service is the one place this
  matters for real: M2+ needs OpenCV/Tesseract/scikit-learn wheels, and 3.11 remains the safer
  floor for those — `ai-service/Dockerfile` pins `python:3.11-slim` explicitly, while local
  sandbox testing for M1's dependency-free scope used the host's 3.14 out of necessity.
- **New dependencies added during implementation**, not in M0's list: `react-router-dom`
  (frontend routing — needed the moment there's more than one screen; upgraded straight to the
  patched v7.18.x line rather than the vulnerable 6.x range, since this is a fresh addition
  with no legacy constraint), `lucide-react` (the icon set this task required), `jjwt`
  (JWT issuing/parsing for the backend — Spring Security itself doesn't include a JWT library),
  `pydantic-settings` (typed env var loading for the AI service), Tailwind/PostCSS/Vitest
  tooling for the frontend.
- **Two accepted, dev/test-tooling-only vulnerabilities** (not shipped code): esbuild's dev-server
  CORS issue has no fix within the Vite 5.x line (only Vite 6+ pulls the patched esbuild), and
  `tinypool`'s prototype-pollution RCE fix only ships in Vitest 5 (which needs Vite 8 — a
  breaking jump outside the documented Vite 5 pin). Both are local dev-server/test-runner-only
  exposure, never reachable by an end user of the deployed app. Revisit if/when the Vite 5 pin
  is deliberately revisited.

## 1. Dependency Versions & Compatibility

Pinned to mutually-compatible, stable (not bleeding-edge) versions. Revisit only with a deliberate upgrade pass, not opportunistically.

| Layer | Choice | Version | Compatibility Note |
|---|---|---|---|
| Frontend runtime | Node.js | 20 LTS pinned in `package.json`/Dockerfile (host has 24 — see §0) | Required by Vite 5.x |
| Frontend build | Vite | 5.4.21 | Stable with React 18 + TS 5; latest 5.x patch |
| Frontend framework | React | 18.3.x | Not React 19 yet — ecosystem (testing libs, component libs) more stable on 18 |
| Language | TypeScript | 5.4.x | Matches Vite 5 toolchain |
| Styling | Tailwind CSS | 3.4.x | Tailwind 4 changed the config format significantly; staying on 3.x avoids churn |
| Routing | react-router-dom | 7.18.x (added in M1 — see §0) | v6 line has an unpatched open-redirect advisory; v7 fixes it and is peer-compatible with React 18 |
| Icons | lucide-react | 0.447.x (added in M1) | The "professional Lucide icons" requirement |
| Test runner | Vitest + Testing Library | 2.1.9 | Matches Vite 5; see §0 for the one accepted tinypool advisory |
| Backend language | Java | 17 (LTS), compiled with `--release 17` | Spring Boot 4.x's Initializr-offered floor; runs on JDK 25 locally, `eclipse-temurin:17-jre-alpine` in Docker |
| Backend framework | Spring Boot | **4.2.0** (corrected from 3.2.x — see §0) | Brings Spring Security 7, Spring Data JPA, Jackson 3 |
| Backend build | Maven | 3.10.x (host-installed) | — |
| DB driver | PostgreSQL JDBC | 42.7.x | Compatible with PostgreSQL 15/16 |
| Migrations | Flyway | 12.x (bundled via Spring Boot 4.2 BOM) | Matches Spring Boot 4.2 managed version |
| JWT | jjwt (api/impl/jackson) | 0.12.6 | Spring Security has no built-in JWT issuing; this is the standard focused library for it |
| AI service language | Python | 3.11 (Docker image) / 3.14 (host, M1-scope deps only — see §0) | 3.11 remains the safer floor once OpenCV/Tesseract wheels land in M2/M3 |
| AI service framework | FastAPI | 0.165.x (resolved — see §0) | Paired with Pydantic v2 |
| Validation | Pydantic | 2.14.x (resolved) | FastAPI 0.165 targets Pydantic v2 |
| Image processing | OpenCV (opencv-python-headless) | 4.9.x | `-headless` avoids pulling GUI deps into a container |
| OCR engine | Tesseract (pytesseract) **or** PaddleOCR | see §2 below | — |
| ML utilities | scikit-learn | 1.4.x | For anomaly detection (M7) |
| Database | PostgreSQL | 16 | Current stable major; 15 acceptable if a managed host lags |
| Containerization | Docker / Docker Compose | Compose v2 (`docker compose`, not `docker-compose`) | — |
| Backend tests | JUnit | 5 (Jupiter, via Spring Boot starter-test) | — |
| AI service tests | Pytest | 8.x | — |
| E2E tests | Playwright | 1.4x.x | Matches current Node 20 |

## 2. OCR Engine: Tesseract vs. PaddleOCR

Both are viable; decision deferred to M3 start with a documented default rather than decided now without data:

- **Tesseract (pytesseract)**: lighter dependency footprint, simpler Docker image, weaker on cheque-style mixed print/handwriting without tuning.
- **PaddleOCR**: better out-of-box accuracy on mixed layouts and some handwriting, heavier image (PaddlePaddle runtime), slower cold start.

**Update (M3 Stage 2):** PaddleOCR (PP-OCRv5 mobile detection + recognition) is now the *first experimental candidate*, evaluated in the isolated `ocr-poc/` folder. This is a feasibility proof of concept only: no accuracy has been measured, and nothing is integrated into the application. Target cheques are Indian-format initially, so the future OCR response schema will include bank name. Tesseract and RapidOCR (ONNX) remain comparison candidates once the real labelled dataset is available.

**Original default for M3 (superseded by the update above)**: start with Tesseract for the simplest path to a working pipeline (faster to containerize, easier to debug), and swap to PaddleOCR behind the same AI-service interface if extraction accuracy on real test cheques proves inadequate. Because the backend only consumes the `/ai/v1/ocr/extract` contract (not the engine internals), this swap costs nothing outside the AI service.

## 3. Why the Backend Owns the Decision (not the AI Service)

The AI service returns scores and findings; only Spring Boot computes Approve/Manual Review/Reject. Rationale:
- Keeps the fraud/risk *policy* (thresholds, weights, hard gates) in one auditable, version-controlled place, separate from the *measurement* code (OCR/CV models) which may be swapped or retrained independently.
- Lets the backend combine AI findings with data the AI service doesn't have (DB-held transaction history, account status) without duplicating DB access into a second service.
- Matches the engineering rule that critical validation failures must be handled separately from numerical risk scores — that branching logic belongs with the data it depends on.

## 4. Why Services Are Stateless / Why Not Merge Them

Considered merging AI processing into the Java backend to simplify deployment. Rejected because:
- Python's OCR/CV/ML ecosystem (OpenCV, Tesseract/PaddleOCR, scikit-learn) has no equivalent-quality Java-native alternative; calling out to Python via JNI/subprocess is messier than a REST boundary.
- A stateless AI service can be scaled/replaced independently of the backend and tested in isolation with Pytest.

## 5. Technical Risks & Mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| OCR accuracy on low-quality scans | Wrong extracted amount/account causes wrong validation | Per-field confidence always stored; low confidence routes to Manual Review, never silently accepted |
| Signature similarity false positives/negatives | Wrongful reject or missed forgery | Signature score is one input among several, never a sole verdict (engineering rule); thresholds tunable, reviewed with real synthetic test sets before go-live |
| Synthetic data not representative of real cheque variety | Pipeline overfits to narrow test cases | Seed a deliberately varied synthetic dataset (multiple layouts, handwriting styles, poor-quality scans) rather than one template |
| AI service becomes a single point of failure | Backend blocked on every cheque | Timeouts + circuit breaker on the backend's AI client; failure routes cheque to Manual Review (fail-safe, not fail-open) |
| PDF uploads (multi-page / vector content) | OCR pipeline assumes raster image | M2 preprocessing step rasterizes PDF pages before handing to OCR; only first page assumed to be the cheque unless specified otherwise |
| Perceptual image hash collisions on near-duplicate check | False duplicate flag on legitimately similar-looking cheques | Combine image hash with exact-match business key; near-duplicate alone routes to Manual Review, not auto-reject |
| JWT secret / DB credentials leakage | Full system compromise | Secrets only via environment variables / Docker secrets; `.env` files gitignored; `.env.example` documents required keys with placeholder values |
| Dependency drift between services (e.g., Pydantic v1 vs v2 habits) | Subtle serialization bugs at the AI/backend boundary | API contracts documented in `api-design.md` treated as the source of truth; contract tests added once implementation begins |

## 6. Testing Strategy Summary

- **JUnit 5**: backend service/repository unit tests, controller slice tests (`@WebMvcTest`), full-context integration tests against a Testcontainers PostgreSQL instance.
- **Pytest**: AI service unit tests per processing stage (preprocessing, OCR parsing, tampering heuristics, anomaly scoring) using fixture images; contract tests validating response shape against `api-design.md`.
- **Playwright**: end-to-end flows — login, upload, review queue, manual decision — run against the full Docker Compose stack in CI.
