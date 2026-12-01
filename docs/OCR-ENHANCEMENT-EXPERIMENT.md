# Experimental OCR enhancement pipeline (feature-flagged, development only)

**Status: experimental.** Not production-ready, and not evidence of better accuracy: it has not been evaluated on any labelled data, and the 40 development labels were already used for model selection (DUALOCR-2). It exists so an operator can review ranked payee candidates with their evidence. Every flag ships **off**. It sits beside the Dual-OCR comparison and does not change it.

## Data flow
```
cheque (standard OCR complete) -> backend EnhanceService (flag app.ocr.enhance.enabled) -> ocr-dual /ai/v1/ocr/enhance (isolated container)
  1. OpenCV variants (original always; the rest only if preprocessing-enabled) -- same size, original never written
  2. one PP-OCRv5 detection per variant, mapped back to ORIGINAL coordinates; PP-OCRv5 and PP-OCRv6 Small each read the same crops (separately)
  3. optional Tesseract on printed fields ONLY when a defined condition holds on the PaddleOCR result (separate output, never merged)
  4. anchors (Pay / or Bearer / Hindi labels) -> handwritten payee region -> candidates (source model, variant, coordinates kept)
  5. transparent ranking -> RANKED or NEEDS_MANUAL_REVIEW
backend stores the complete result UNMODIFIED as a JSON file on the cheque storage volume; the audit log holds its path + SHA-256 + counts (no values)
operator presses "Use as payee" -> existing ConfirmationService (versioned, audited); the server copies the candidate text from the stored run
```
No database migration: results are files on the existing storage volume, audit rows are existing `audit_logs`.

## Image variants (OpenCV)
| Variant | What it does | Notes |
|---|---|---|
| original | unchanged baseline | always read first |
| deskew | rotate by the median angle of long near-horizontal lines, only if 0.3-10 degrees | affine matrix kept; detections map back exactly; no 90-degree rotation guessing; a no-op is not read again |
| denoise | bilateral filter (d=5, sigma 25/5) | mild, edge-preserving |
| contrast | CLAHE on the lightness channel (clip 2.0, 8x8) | colours untouched |
| adaptive | Gaussian adaptive threshold | the likeliest to erase pen strokes; reported but kept out of `combined` |
| combined | deskew -> denoise -> contrast | no binarisation |
Guard: a variant must keep at least 70% of the original's dark strokes (and not erase half the ink), else it is reported as `STROKE_LOSS_RISK` and **not read**.

## Tesseract fallback (printed fields only)
Runs only if `tesseract-enabled` AND, for chequeNumber / ifsc / bankName, the PaddleOCR result of the original image shows: `NOT_FOUND_BY_BOTH_MODELS`, `MODELS_DISAGREE`, or `LOW_CONFIDENCE_IN_ALL_MODELS` (each model against the fixed 0.90 production threshold on its own scale). Page (psm 11) and bottom band (psm 6) are read; the production field rules are applied to those lines. Output carries engine, version, raw TSV, confidence (Tesseract's own scale), field, processing time, and which PaddleOCR model it agrees with (reported, never used to pick). Not assumed better; not used for handwriting.

## Anchors and candidates
Label table (data in `payee.py`): "Pay", "or Bearer", "or Order", and the Hindi labels "अदा करें" / "या धारक को". Region: both anchors on one row -> between them; Pay only -> to its right; Bearer only -> to its left; label merged with the name on one line -> that line (label stripped); **no anchor** -> a general body band, with the position penalised. Excluded (and listed with the reason): label-only lines, printed-lexicon-only lines, microprint (<45% of anchor height), oversized text (>3x, watermark-like), amount words, digit lines.

## Ranking (documented in every response)
`score = sum(weight_i * factor_i) / sum(weights assessed) - penalties`, clamped to 0..1. Weights: anchor relation 0.20, region membership 0.15, text quality 0.15, within-model confidence rank 0.10, PP-OCRv5/v6 agreement 0.20, variant consistency 0.20. Factors that cannot be assessed (e.g. variant consistency when only the original ran) are named and left out, with the weights re-normalised. **Confidence is never compared across engines**: it is turned into a rank among that same model's own readings. Penalties: printed-word contamination, digits, stripped label, region mismatch. Not a probability, not calibrated, not a fraud score.
`NEEDS_MANUAL_REVIEW` when: no candidates; score < 0.50; fewer than 2 independent supports (model x variant); top two within 0.10; penalty > 0.20; no anchor found.

## API (reads: any role; writes: ADMIN/OPERATOR; flags default false)
`GET /api/v1/ocr-enhancement/status` · `POST /cheques/{id}/ocr-enhancement` · `GET /cheques/{id}/ocr-enhancement` · `POST /cheques/{id}/ocr-enhancement/payee-selection {runId, rank, expectedVersion}`

## Run it (development)
Add to `docker/.env` (all optional, default false): `APP_OCR_ENHANCE_ENABLED=true`, `APP_OCR_ENHANCE_PREPROCESSING=true`, `APP_OCR_ENHANCE_TESSERACT=true`. Then rebuild `ocr-dual`, `backend`, `frontend` with the Dual-OCR command (see the completion report). Rollback: set the flags back to false (or remove them) and recreate `backend`.
