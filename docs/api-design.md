# API Design

Two API surfaces exist: **Frontend ↔ Backend** (public-facing, JWT-secured) and **Backend ↔ AI Service** (internal, API-key-secured). The AI service is never called directly by the frontend.

## 1. Conventions

- Base path: `/api/v1` (backend), `/ai/v1` (AI service).
- Auth: `Authorization: Bearer <JWT>` on all backend endpoints except `/api/v1/auth/login`.
- Internal auth: `X-Internal-Api-Key: <key>` on all AI service endpoints.
- Content type: `application/json`, except uploads which use `multipart/form-data`.
- All list endpoints are paginated: `?page=0&size=20`.

### Error Format (all services)

```json
{
  "timestamp": "2026-11-27T10:15:30Z",
  "status": 422,
  "errorCode": "ACCOUNT_NOT_FOUND",
  "message": "No bank account matches the extracted account number.",
  "path": "/api/v1/cheques/7c2e.../validate"
}
```

| HTTP Status | Meaning |
|---|---|
| 400 | Malformed request / failed input validation |
| 401 | Missing or invalid auth token |
| 403 | Authenticated but not authorized for this role |
| 404 | Resource not found |
| 422 | Business-rule failure (e.g., closed account, duplicate cheque) |
| 503 | Downstream dependency (AI service/DB) unavailable |

## 2. Frontend ↔ Backend API

### 2.1 Auth

**POST `/api/v1/auth/login`**
```json
// Request
{ "username": "jsmith", "password": "••••••••" }
```
```json
// Response 200
{ "accessToken": "eyJ...", "expiresIn": 3600, "role": "REVIEWER", "username": "jsmith" }
```

### 2.2 Cheque Upload (M2)

**POST `/api/v1/cheques` (multipart/form-data)** � ADMIN, OPERATOR only.
Fields: `file` (JPEG/PNG/PDF, max 10MB). Type is detected from the file's bytes, never from the client's `Content-Type` or filename.
```json
// Response 201 Created (M2: upload only; no processing happens yet, so no 202/PROCESSING)
{
  "chequeId": "7c2e9f20-...",
  "status": "UPLOADED",
  "originalFilename": "scan.jpg",
  "contentType": "image/jpeg",
  "fileSizeBytes": 9743,
  "uploadedBy": "operator.demo",
  "uploadedAt": "2026-11-27T10:00:00Z"
}
```
- 400 with `errorCode` `UNSUPPORTED_FILE_TYPE`, `FILE_TOO_LARGE` or `INVALID_FILE` (empty, corrupted image, incomplete PDF); the AI service is never invoked for a rejected upload. PDF validation is basic (header + `%%EOF` trailer), not complete PDF security validation.
- 403 for REVIEWER. Files above ~11MB are stopped by nginx with a plain 413.
- The storage path is never returned to clients; files are not served publicly.

**GET `/api/v1/cheques?page=0&size=20`** � ADMIN, OPERATOR, REVIEWER. Returns `{content[], page, size, totalElements, totalPages}` of the upload records above, newest first. **GET `/api/v1/cheques/{id}`** returns one record (404 `NOT_FOUND` if unknown).

### 2.3 Cheque Status & Results (M3–M8)

**GET `/api/v1/cheques/{id}`**
```json
// Response 200
{
  "chequeId": "7c2e9f20-...",
  "status": "MANUAL_REVIEW",
  "chequeNumber": "001245",
  "amount": 4500.00,
  "payeeName": "Jordan Rivera",
  "chequeDate": "2026-11-20",
  "decision": "MANUAL_REVIEW",
  "compositeRiskScore": 0.61,
  "ocrConfidenceScore": 0.94,
  "criticalValidationFailure": false,
  "decisionReasons": [
    "amount_exceeds_recent_average_by_280%",
    "signature_similarity_below_threshold"
  ]
}
```

**GET `/api/v1/cheques/{id}/ocr`** — full OCR extraction detail with per-field confidence.
```json
// Response 200
{
  "engineUsed": "tesseract",
  "fields": {
    "payeeName": { "value": "Jordan Rivera", "confidence": 0.97 },
    "amountNumeric": { "value": 4500.00, "confidence": 0.95 },
    "amountWords": { "value": "Four thousand five hundred", "confidence": 0.88 },
    "chequeDate": { "value": "2026-11-20", "confidence": 0.91 },
    "accountNumber": { "value": "0019283746", "confidence": 0.99 },
    "routingNumber": { "value": "021000021", "confidence": 0.99 },
    "chequeNumber": { "value": "001245", "confidence": 0.96 }
  },
  "processedAt": "2026-11-27T10:02:00Z"
}
```

**GET `/api/v1/cheques/{id}/fraud-analysis`** — duplicate flags, tampering score, signature score, anomaly score, itemized `findings`.
```json
// Response 200
{
  "exactDuplicateFound": false,
  "nearDuplicateImageFound": false,
  "tamperingScore": 0.31,
  "signatureSimilarityScore": 0.42,
  "anomalyScore": 0.77,
  "findings": [
    { "type": "tampering", "detail": "font discontinuity detected near amount field", "confidence": 0.58 },
    { "type": "anomaly", "detail": "claimed amount is 8.3 std-dev above historical mean", "confidence": 0.77 }
  ],
  "analyzedAt": "2026-11-27T10:04:00Z"
}
```

### 2.4 Dashboard & Queue (M9)

**GET `/api/v1/cheques?status=MANUAL_REVIEW&page=0&size=20`** — paginated queue.

**GET `/api/v1/dashboard/stats`**
```json
{
  "pendingReview": 12,
  "approvedToday": 48,
  "rejectedToday": 3,
  "averageRiskScore": 0.22
}
```

### 2.5 Manual Review (M9)

**POST `/api/v1/cheques/{id}/manual-review`**
```json
// Request
{ "decision": "APPROVED", "comments": "Signature verified manually against account file." }
```
```json
// Response 200
{ "chequeId": "7c2e9f20-...", "status": "REVIEWED_APPROVED", "reviewedBy": "jsmith", "reviewedAt": "2026-11-27T11:00:00Z" }
```
- Restricted to `REVIEWER`/`ADMIN` roles (403 otherwise).

### 2.6 Audit Log (M10)

**GET `/api/v1/audit-logs?entityType=CHEQUE&entityId={id}`**
```json
{
  "content": [
    {
      "action": "RISK_SCORED",
      "performedBy": "SYSTEM",
      "oldValue": null,
      "newValue": { "decision": "MANUAL_REVIEW", "compositeRiskScore": 0.61 },
      "createdAt": "2026-11-27T10:05:00Z"
    }
  ],
  "page": 0, "totalElements": 4
}
```

## 3. Backend ↔ AI Service API (internal)

### 3.1 OCR extraction (M4)

**POST `/ai/v1/ocr/extract` (multipart/form-data: `file`; header `X-Internal-Api-Key`)** - JPEG, PNG or PDF (max 10 MB, max 5 PDF pages, max 40 MP per page). Engine: standard PaddleOCR PP-OCRv5 mobile, CPU, offline.
The service only extracts. It never approves/rejects, and OCR confidence is not a fraud score.
```json
// Response 200 (invented example values)
{
  "engineUsed": "paddleocr-ppocrv5-mobile-standard",
  "imageSha256": "<sha-256 of the received bytes; the backend checks it against the stored file>",
  "pageCount": 1, "selectedPage": 1,
  "fields": {
    "chequeNumber":  { "value": "123456",      "confidence": 0.97, "status": "DETECTED",  "verification": "EVALUATED_RULE" },
    "bankName":      { "value": "AXIS BANK",   "confidence": null, "status": "DETECTED",  "verification": "PROXY_CONSISTENCY" },
    "ifsc":          { "value": "UTIB0001234", "confidence": 0.98, "status": "DETECTED",  "verification": "EVALUATED_RULE" },
    "accountNumber": { "value": null, "confidence": null, "status": "NOT_FOUND", "verification": "UNVERIFIED_HEURISTIC" },
    "payeeName":     { "value": null, "confidence": null, "status": "NOT_FOUND", "verification": "UNVERIFIED_HEURISTIC" },
    "amountNumeric": { "value": null, "confidence": null, "status": "NOT_FOUND", "verification": "UNVERIFIED_HEURISTIC" },
    "amountWords":   { "value": null, "confidence": null, "status": "NOT_FOUND", "verification": "UNVERIFIED_HEURISTIC" },
    "chequeDate":    { "value": null, "confidence": null, "status": "NOT_FOUND", "verification": "UNVERIFIED_HEURISTIC" }
  },
  "ocrConfidence": 0.95,
  "regions": [ { "page": 1, "text": "...", "confidence": 0.93, "bbox": [0, 0, 100, 40] } ],
  "manualReview": { "recommended": true, "reasons": ["PAYEE_NOT_DETECTED", "DATE_NOT_DETECTED"] },
  "processingMs": 9800
}
```
- `status`: `DETECTED` | `NOT_FOUND` | `UNSUPPORTED` (bank outside the four supported). `value` is `null` unless `DETECTED`; nothing is ever invented or reconstructed.
- `verification`: `EVALUATED_RULE` = frozen M3.7-2 rule (cheque number: position-aware; IFSC: strict format only). `PROXY_CONSISTENCY` = bank from keyword + IFSC prefix (Axis, Canara, ICICI, Syndicate only). `UNVERIFIED_HEURISTIC` = simple pattern with no ground truth or accuracy measurement.
- Errors use the standard envelope: 400 `INVALID_FILE`, 413 `FILE_TOO_LARGE`, 415 `UNSUPPORTED_FILE_TYPE`, 422 `UNREADABLE_FILE` / `UNACCEPTABLE_IMAGE_SIZE` / `TOO_MANY_PAGES`, 401 `UNAUTHENTICATED`, 503 `OCR_ENGINE_UNAVAILABLE`, 504 `OCR_TIMEOUT`, 500 `OCR_FAILED`.
- `imageQuality` and `imageHash` from the M1 draft are not implemented (later milestones).

**Backend to frontend (JWT)**
- `POST /api/v1/cheques/{id}/ocr` (ADMIN, OPERATOR) -> 202 with the cheque; OCR runs in the background. 409 `OCR_IN_PROGRESS` / `OCR_ALREADY_COMPLETED`; 503 `OCR_BUSY`. Also the retry path after `OCR_FAILED`.
- `GET /api/v1/cheques/{id}/ocr` (any authenticated role) -> `{ chequeId, status, errorCode, retryable, processedAt, manualReviewRecommended, result }` where `status` is `UPLOADED | OCR_PROCESSING | OCR_COMPLETED | OCR_FAILED` and `result` is the validated response above.
- Failure codes: `AI_SERVICE_UNAVAILABLE`, `AI_SERVICE_TIMEOUT`, `AI_SERVICE_ERROR`, `AI_SERVICE_AUTH_FAILED`, `AI_SERVICE_NOT_CONFIGURED`, `AI_RESPONSE_INVALID`, `AI_REJECTED_<code>`, `STORED_FILE_INTEGRITY_FAILED`, `OCR_BUSY`, `OCR_INTERNAL_ERROR`.

**M5 - operator confirmation and validation (backend to frontend, JWT; no AI-service involvement)** - full design: `docs/M5-VALIDATION-ENGINE-DESIGN.md`
- `GET /api/v1/cheques/{id}/confirmations` (any role) - OCR snapshot, current confirmation and an optional masked account suggestion per field (`ACCOUNT_NUMBER`, `PAYEE_NAME`, `CHEQUE_DATE`, `EXPECTED_PAYEE`).
- `PUT /api/v1/cheques/{id}/confirmations/{field}` (ADMIN, OPERATOR) - body `{action: CONFIRM_AS_READ|CORRECT|MARK_UNREADABLE, value?, expectedVersion}`; appends a version. 409 `OCR_NOT_COMPLETED`, `NO_OCR_VALUE_TO_CONFIRM`, `CONFIRMATION_CONFLICT`; 400 `CONFIRMATION_VALUE_INVALID`, `CONFIRMATION_ACTION_INVALID`, `CONFIRMATION_FIELD_INVALID`.
- `GET /api/v1/cheques/{id}/confirmations/{field}/history` (ADMIN, REVIEWER).
- `POST /api/v1/cheques/{id}/validation` (ADMIN, OPERATOR) - runs the six rules over the current confirmations; 409 `OCR_NOT_COMPLETED`, 409 `VALIDATION_IN_PROGRESS`. `GET .../validation` (any role, latest run with `stale`, or `status: NOT_RUN`). `GET .../validation/history` (ADMIN, REVIEWER).
- A run returns `overall`, `criticalFailure`, `manualReviewRequired`, `bankingSource` and one result per rule (`outcome` PASS/FAIL/INCONCLUSIVE/NOT_APPLICABLE/ERROR, `severity`, `codes`, `evidence`, `policy`, `references`). Descriptive only: no decision, approval, risk or fraud field.

### 3.2 Fraud analysis (M6) - evidence only

Superseded: the M1 draft with single `tamperingScore` / `signatureSimilarityScore` / `anomalyScore` fields. M6 returns facts, ordinal indicators and quality measures. No probability, similarity or verdict exists in any response. Full design: `docs/M6-FRAUD-DETECTION-DESIGN.md`.

**AI service (internal key, stateless, offline):**
- `POST /ai/v1/fraud/integrity` (file) -> `{ applicable, reasons[], facts[{code,detail}], indicators[{code, strength, regions[{page,bbox}], detail}], limitations[], pagesAnalysed }`. Facts are deterministic file-structure observations (`SOFTWARE_TAG_PRESENT`, `EDITOR_SOFTWARE_TAG`, `PDF_MULTIPLE_REVISIONS`). The only indicator is `NOISE_LEVEL_INCONSISTENCY`, uncalibrated and capped at `WEAK`.
- `POST /ai/v1/fraud/signature/assess` (file, form field `boxes` = OCR text boxes only) -> `{ located, region, locatorSupport, quality{usable, flags, measures}, comparisonPerformed:false, limitations[] }`. Locates the region and rates the crop quality. There is no comparison endpoint.

**Backend (JWT):**
| Method | Path | Roles | Notes |
|---|---|---|---|
| POST | `/api/v1/cheques/{id}/fraud-analysis` | ADMIN, REVIEWER | 202, asynchronous; 409 `OCR_NOT_COMPLETED`, 409 `FRAUD_ANALYSIS_IN_PROGRESS`, 503 `FRAUD_BUSY`. |
| GET | `/api/v1/cheques/{id}/fraud-analysis` | ADMIN, REVIEWER | Latest run (`NOT_RUN` if none): `reviewPriority` (`NONE_RAISED`/`ELEVATED`/`HIGH`), `modules[]`, `findings[]` by tier (`VERIFIED_FINDING`, `SUSPICIOUS_INDICATOR`, `INCONCLUSIVE`), `modulesNotAssessed[]`, `context` (OCR confidence and M5 summary side by side), `stale`, `notice`. Audited. |
| GET | `/api/v1/cheques/{id}/fraud-analysis/history` | ADMIN, REVIEWER | All runs. |
| GET | `/api/v1/cheques/{id}/fraud-referral` | any authenticated | Neutral status only: `NOT_ANALYSED`, `IN_PROGRESS`, `ANALYSED`, `REFERRED_FOR_REVIEW`. |
| GET | `/api/v1/cheques/{id}/image` | ADMIN, REVIEWER | The original upload for the evidence view; `no-store`, `nosniff`, `sandbox`; audited. |
Every module is disabled by default (`app.fraud.modules.*`); a disabled module reports `NOT_ASSESSED` / `MODULE_DISABLED`. The band is an investigation-priority label, not a probability or a decision.

### 3.3 Health Checks

**GET `/ai/v1/health`** -> `{ "status": "ok", "ocrEngine": "paddleocr-ppocrv5-mobile-standard", "openCvVersion": "4.x" }` (`ocrEngine`/`openCvVersion` are `null` until the engine is loaded; `status` is `degraded` if loading failed)
Used by the backend's dependency health check and Docker healthcheck.

## 4. Versioning & Backward Compatibility

Both APIs are versioned via URL prefix (`/v1`). Breaking changes ship as `/v2` alongside the old version until the frontend/backend are migrated — no in-place breaking changes to a shipped version.

### M7 Stage 1 - AMOUNT confirmation (addition to the M5 confirmation API)
`PUT /api/v1/cheques/{id}/confirmations/AMOUNT` uses the existing request shape and rules (ADMIN, OPERATOR; REVIEWER read-only; `expectedVersion` conflicts return 409). `GET .../confirmations` now lists five fields. Policy: the OCR amount is never confirmed automatically. `CONFIRM_AS_READ` copies the server-side OCR reading (409 `NO_OCR_VALUE_TO_CONFIRM` when none). `CORRECT` accepts plain decimals only (digits, optional `.` and 1-2 decimals; no sign, comma, exponent or space), more than zero and at most `app.confirmation.max-amount` (default 999999999.99, i.e. 99,99,99,999.99 in Indian grouping). The value is stored with exactly two decimals; currency (rupees) is assumed and not stored. Invalid input returns 400 `CONFIRMATION_VALUE_INVALID` without echoing the value. Audit rows record the field, version and status only, never the amount.

### M7 Stage 2 - ANOMALY module registered (addition to the M6 fraud API)
`GET/POST .../fraud-analysis` now reports five modules: the four M6 modules plus `ANOMALY`. The flag `app.fraud.modules.ANOMALY` is `false` in every shipped configuration, so the module returns `NOT_ASSESSED` with reason `MODULE_DISABLED` (or `MODULE_NOT_IMPLEMENTED` if someone enables the flag before any detector exists). It never produces a finding in Stage 2 and never changes the review-priority band. No new endpoint was added.

### M7 Stage 3 - ANOMALY detectors (addition to the M6 fraud API)
When `app.fraud.modules.ANOMALY` is switched on (it is off everywhere), the `ANOMALY` module can add `SUSPICIOUS_INDICATOR` findings (`AMOUNT_HIGH_FOR_ACCOUNT`, `AMOUNT_LOW_FOR_ACCOUNT`, `AMOUNT_STEP_CHANGE`, `CHEQUE_FREQUENCY_BURST`, `NEW_PAYEE_FOR_ACCOUNT`; strength WEAK or MODERATE only, each with `comparedWith`) and `INCONCLUSIVE` findings (`INSUFFICIENT_*`, `*_NOT_CONFIRMED`, `ACCOUNT_NOT_RESOLVED`). Module `measurements` carry one record per detector (A1, A2, A4, A5) including normal results. No endpoint, field or role rule changed. See `docs/M7-ANOMALY-DETECTORS.md`.

### M7 evidence traceability
Anomaly indicators carry `references` (`type` CHEQUE, `id`, `matchedOn` one of `BASELINE_RECORD`, `RECENT_RECORD`, `SAME_WINDOW`) pointing at the earlier records they were compared with, and the module `measurements` include `baselinePolicy` (`anomaly.eligibility.1`) and, per detector, `baselineOldestConfirmedAt` / `baselineNewestConfirmedAt`.

### Cheque image access (OCR field highlighting)
`GET /api/v1/cheques/{id}/image` is now open to ADMIN, REVIEWER and OPERATOR: ADMIN and REVIEWER may view any cheque; an OPERATOR only a cheque they uploaded (403 `IMAGE_ACCESS_DENIED` otherwise, 404 for an unknown id, 401 without a token). Views and refused attempts are audited (`CHEQUE_IMAGE_VIEWED`, `CHEQUE_IMAGE_ACCESS_DENIED`). Headers unchanged: `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox`. See `docs/OCR-FIELD-HIGHLIGHTING.md`.


### M8 - decision recommendation (additive; `docs/M8-RISK-DECISION-DESIGN.md`)
`POST /api/v1/cheques/{id}/decision` (ADMIN, REVIEWER) computes and stores a recommendation from the STORED M5, M6 and M7 results; it never starts any analysis. `GET .../decision` (ADMIN, REVIEWER) returns the latest, `GET .../decision/history` (ADMIN, REVIEWER) all, `GET .../decision-referral` (any authenticated role) a neutral status only (`NOT_ANALYSED`, `ANALYSED`, `REFERRED_FOR_REVIEW`). OPERATOR gets 403 on the first three. The engine ships disabled (`app.decision.enabled=false`): POST returns 409 `DECISION_ENGINE_DISABLED`, GET returns `NOT_RUN`. The response carries `recommendation`, `riskCategory`, `decidingGate`, ordered `reasons` (fixed codes and evidence references), `evidenceStatus` (kept apart from the recommendation), `limitations` and `stale`; there is no score, probability or confidence field. The earlier `compositeRiskScore` and `ocrConfidenceScore` sketch in section 2.3 is superseded for M8 and is NOT implemented.
