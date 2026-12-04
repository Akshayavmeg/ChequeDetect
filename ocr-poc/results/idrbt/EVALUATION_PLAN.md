# IDRBT evaluation plan (PROPOSED, not run; awaiting approval)

Inputs verified read-only (see dataset_verification*.json, dataset_manifest.json with SHA-256 of all 112 TIFFs).
Three layers are always reported separately and never merged into one "accuracy" number.

## Layer 1: field localisation (needs only the six GT boxes)
Run the hybrid pipeline on each full page. For each GT box (date, amount, ifsc, acno, sign, name):
- hit@in-box: at least one detected polygon with >=50% of its own area inside the GT box
- coverage: area(union of detected polygons inside the box) / area(GT box)
- best IoU between GT box and the union box of detections inside it, reported at 0.3 and 0.5
- per-cheque: all text fields hit. Signature is localisation-only (not text).
Thresholds above are fixed now, before any result is seen. Count of detections outside all GT boxes is reported but is not "precision" (cheques carry unannotated printed text).

## Layer 2: text accuracy, only where ground truth exists
- Bank name: xlsx BANK NAME (4 classes) vs OCR text of the full page (exact / fuzzy match).
- IFSC: format validity (^[A-Z]{4}0[A-Z0-9]{6}$) and bank-code prefix consistent with the xlsx bank. This is a proxy, not a transcription match.
- Date, amount, payee name, account number: NO transcriptions in the dataset, so CER / exact match cannot be computed. Pending the user's answer on the "LETTERS WRITTEN" columns, or on supplying transcriptions.

## Layer 3: confidence
Per-field confidence distributions for GT-matched detections. Calibration (accuracy vs confidence) only for the fields in Layer 2 that have a correctness signal. Confidence is never reported as accuracy.

## Run protocol
Dataset mounted read-only, container --network none, hybrid cpu_threads=2, 3 warm-up images then one pass over all images (also the standard pipeline as comparator). Outputs only to ocr-poc/results/idrbt/. No tuning on results. The supplied 11-image test split stays sealed for any later tuned run. Latency/memory recorded per image.
