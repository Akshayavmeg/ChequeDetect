# Experimental Dual-OCR comparison (feature-flagged, development only)

**Status: experimental.** Not production-ready, not a replacement for PP-OCRv5, and not independent evidence of improvement. It exists so operators can compare two readings of the same cheque side by side. It follows from the exploratory DUALOCR-2 evaluation (`ocr-poc/results/dual_ocr_runs/RESULTS.md`, `ADDENDUM_9B.md`), whose labels were already used for model selection.

## Architecture (the R-B shape)
```
upload -> standard OCR (unchanged, ai-service, PP-OCRv5 pipeline) -> ocr_extractions (unchanged)
                                     |
operator presses "Run comparison"    v   (only when app.ocr.dual.enabled=true)
backend DualOcrService ---> ocr-dual (isolated container, internal network, 3 GB, 2 threads, weights read-only)
                              1. ONE PP-OCRv5 mobile detection  (hybrid_ocr crop code, as evaluated)
                              2. PP-OCRv5 mobile recogniser  -> baseline  extraction  (production extract rules)
                              3. PP-OCRv6 Small recogniser   -> candidate extraction  (same regions, independent)
                           <--- both results side by side; never merged, ranked or chosen
backend stores them in dual_ocr_runs / dual_ocr_results (one row per model, with model name, hash, version, detector, coordinates)
operator picks a value per field -> existing ConfirmationService (versioned, audited) + dual_ocr_selections (which source) + audit event
```
The PP-OCRv6 *detector* is not used. Higher confidence never selects anything. Nothing approves or rejects a payment.

## Files
- `ocr-dual/` experimental service (own Dockerfile; copies the production extraction code from `ai-service/app/ocr` unchanged, and `ocr-poc/scripts/hybrid_ocr.py` verbatim).
- `backend/.../dualocr/` entities, client, validator, service, controller. `database/migrations/V12__dual_ocr_experiment.sql` (additive).
- `frontend/src/components/DualOcrPanel.tsx` (rendered inside the cheque extraction dialog; hidden unless the flag is on).
- `docker/docker-compose.dual-ocr.yml` override + profile `dual-ocr`.

## API (all under /api/v1, existing JWT auth; reads: any role, writes: ADMIN/OPERATOR)
| Method | Path | Notes |
|---|---|---|
| GET | `/dual-ocr/status` | `{enabled, architecture, ...}` |
| POST | `/cheques/{id}/dual-ocr` | run; 409 `DUAL_OCR_DISABLED` / `OCR_NOT_COMPLETED` / `DUAL_OCR_BUSY`; 502 `DUAL_OCR_FAILED` |
| GET | `/cheques/{id}/dual-ocr` | latest run (`DISABLED`, `NOT_RUN`, `COMPLETED`, `FAILED`) |
| POST | `/cheques/{id}/dual-ocr/selections` | `{runId, field, source: BASELINE\|CANDIDATE\|MANUAL, value?, expectedVersion}` |
The standard `POST/GET /cheques/{id}/ocr` and its nine-key response are unchanged.

## Start it locally (development)
1. In `docker/.env` set `DUAL_OCR_V5_MODELS` (folder with `PP-OCRv5_mobile_det` + `PP-OCRv5_mobile_rec`) and `DUAL_OCR_V6_MODELS` (folder with `PP-OCRv6_small_rec`), absolute host paths.
2. `cd docker && docker compose -f docker-compose.yml -f docker-compose.dual-ocr.yml --profile dual-ocr up -d --build ocr-dual backend`
   (this recreates the backend container with the flag on; the other services are untouched).
3. Log in, open a cheque whose standard OCR is complete, and use "Experimental Dual-OCR comparison". Stop: `docker compose ... --profile dual-ocr stop ocr-dual` and recreate the backend without the override.
Without the override file everything runs exactly as before (flag default `false`).
