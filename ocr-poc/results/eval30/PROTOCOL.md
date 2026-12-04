# eval30-1: one-time sealed-test OCR evaluation (frozen BEFORE any OCR was run on the 30 test images)

Status: frozen. Any change after the run = a new protocol version and cannot be reported as this one.

## Data
- 30 IDRBT test images from the frozen split (`proposed_split.json`, SHA-256 starts `d1d5a49e`), evaluation only. No training, no fine-tuning, no tuning on these labels.
- Ground truth: `idrbt-groundtruth/test30_ground_truth.csv` (read-only; SHA-256 starts `2e7b9a5a`). Fields whose label still contains `?` are NOT scored (3 fields).
- Run containers never mount the ground truth. Raw recognised text is written only to `C:\Users\aksha\datasets\idrbt-eval30\` (outside OneDrive). This folder holds numbers only.

## Systems (all: PP-OCRv5 mobile detector, orientation/unwarp/textline steps off, CPU, 2 threads, offline container, 3 GB memory cap with no swap)
- `prod`: recogniser PP-OCRv5_mobile_rec (the production configuration; images decoded with the production document loader)
- `en_mobile`: recogniser en_PP-OCRv5_mobile_rec (Apache-2.0, hash-verified)
- `server`: recogniser PP-OCRv5_server_rec (Apache-2.0, hash-verified; the English-server model named earlier does not exist)
- `trocr`: microsoft/trocr-base-handwritten (MIT, hash-verified), fp32, greedy decoding, run on the detector's text-line boxes (from the `prod` run) whose centre lies in the fixed band 3%..60% of the page height. Evaluated for text presence only (no extractor).
- One warm-up on one DEVELOPMENT image per run (discarded). Each system runs once.

## Metrics (descriptive; no pass/fail threshold, no model selection)
- E2E (prod, en_mobile, server): the PRODUCTION extractor (`ai-service/app/ocr/extract.py`, imported unchanged) on the OCR lines; exact match to the label after normalisation (cheque number and date: exact string; amount: equal as a number; words and payee: lower-case letters and single spaces).
- PRES (all systems): extractor-independent text presence. Cheque number / figures / date: the label's digits occur in some line (date as ddmmyyyy). Words / payee: best consecutive-line window (1-4 lines words, 1-3 payee), semi-global character edit distance / label length (printed words around the label are free); "present" = distance 0, "near" = <= 0.2. Reported for the full page and for the fixed body band (3%..60%); TrOCR is comparable only in the body band; the cheque number is outside that band.
- Wilson 95% intervals; paired comparison with `prod`: discordant counts and exact McNemar p (descriptive; no multiplicity adjustment).
- Latency per image, load time and peak memory per system.
- Selector note: cheque number and date can still be read from printed/boxed text, so a high score there does not show handwriting skill. The handwriting-bearing fields are payee, amount in words, amount in figures and the (handwritten) date.

## Out of scope
No code, model, threshold, dependency or database change in the application; no integration of any candidate into production; no external service or upload.

## Addendum A (made before any test image was OCR'd)
The first launch aborted on the warm-up (development) image: the production document loader accepts only JPEG, PNG and PDF, so it rejected the IDRBT TIFF files. No test image was processed and no raw output was written. The runner was changed to pass the TIFF path directly to the same PaddleOCR engine (as the M3.7 runs did), with the image size read via PIL; the engine settings, extractor and metrics are unchanged. The scripts' hashes were re-frozen. Consequence: the production API itself cannot accept these TIFFs, so this evaluation measures the engine/extractor on the scans, not the upload path.
