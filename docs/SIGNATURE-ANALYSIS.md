# Signature Analysis

Page: **Signature Analysis** (sidebar, all roles; an OPERATOR sees only own uploads). A review aid. It never approves, rejects or pays, and a mismatch is not proof of fraud.

## Flow
cheque image + OCR **cheque number** (operator-confirmed value if any, else the OCR reading) -> Java `POST /api/v1/cheques/{id}/signature-analysis` -> AI service `POST /ai/v1/signature/analyze`
(extract signature with OpenCV -> exact cheque-number lookup -> Siamese comparison -> verdict). The OCR account number is passed for display only and is **not** a lookup key.

## Reference dataset (`validation-dataset/signature-dataset-112`)
110 signature crops (two of the 112 cheques have no signature). The workbook `Signature_Dataset_112_with_Cheque_Number.xlsx` has Account Number, Signature Image, **Cheque Number**
(original `Signature_Dataset_112.xlsx` was locked by Excel and is unchanged; a byte-identical `.BACKUP_before_cheque_number.xlsx` exists). Cheque numbers come from
`Cheque_Extracted_Attributes.xlsx`, joined through each crop's source cheque filename (not by row order): 110 of 110 mapped, 0 missing, 0 ambiguous, all unique, accounts agree,
7 have leading zeros (stored as text). `ai-service/app/signature_analysis/data/reference_index.json` is the runtime index.

## Lookup rules
Remove spaces/hyphens, keep leading zeros, exact match only. No cheque number -> NOT AVAILABLE; no match -> REFERENCE NOT FOUND; several records -> AMBIGUOUS (no reference used).
**The reference is the signature of the same cheque: a record-level comparison, not an independent specimen. It does not verify the account holder's identity.**

## Model
Siamese CNN (shared encoder, 8-16-32-48 channels, 128-d embedding, cosine similarity), calibrated to a 0-100 *Signature Similarity Score* (a model similarity score, not a probability
of authenticity). Training is self-supervised (no forgery or same-signer labels exist); `scripts/train_snn.py` is memory-guarded. **No weights exist yet**: until trained, comparison is
NOT AVAILABLE and no score is shown. The 30 sealed signatures are never used for training, calibration or thresholds. Extraction rules were measured against all 110 hand-measured
boxes (mean IoU 0.80), so that figure is not a blind result.

## Deployment note
The AI service reads the dataset from `SIGNATURE_DATASET_DIR` (default `/data/signature-dataset-112`); it must be mounted read-only and is never served statically. `torch` (CPU) is required only when weights exist.
