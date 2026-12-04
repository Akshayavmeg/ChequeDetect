# DUALOCR-2: evaluation protocol (FROZEN before any run; supersedes DUALOCR-1)

Exploratory comparison of the production PP-OCRv5 recogniser, an English PP-OCRv5 reference, and PP-OCRv6 Small as an experimental handwriting recogniser. Numbers only: no cheque text or label values appear in any report. Frozen 2026-11-30 (version 2); see `FREEZE.json`. DUALOCR-1 (`ocr-poc/results/dual_ocr/`) is preserved unchanged as the superseded version; section 12 lists every change from it.

## 0. Status and honesty statement
- **Exploratory only.** The 40 development labels were already used for model selection in M3.8. Results from them cannot demonstrate independent improvement. No fresh held-out labelled samples exist now.
- **No claim of 95% accuracy**, and none of "PP-OCRv6 is better", will be made from this protocol.
- **Nothing is integrated.** Backend, database, frontend, production OCR code and configuration, M1-M9 are not touched. The experimental model is never loaded into the production OCR process.
- Not run yet. No harness exists yet. Each stage needs your explicit approval.

## 1. Systems compared
| ID | Role | Detector | Recogniser | Weights (hashes in `MANIFEST.json`) |
|---|---|---|---|---|
| S0 | **Production baseline** | PP-OCRv5_mobile_det | PP-OCRv5_mobile_rec | `ocr-poc/models/official_models/...`, verified byte-identical to the files baked into the production image `docker-ai-service` (15591686bdb0) |
| S1 | English reference | PP-OCRv5_mobile_det | en_PP-OCRv5_mobile_rec | `trocr-poc-models/en_PP-OCRv5_mobile_rec` |
| S2 | v6 Small recogniser-only | existing v5 detections (saved polygons) | PP-OCRv6_small_rec (commit bd619643) | `ppocrv6-models`, Apache-2.0, pinned |
| S3 | v6 Small full pipeline | PP-OCRv6_small_det (commit 106c9759) | PP-OCRv6_small_rec | same |
S2 is the proposed "v6 Small on existing PP-OCRv5 detections". S3 is the full detector plus recogniser pipeline. Paddle versions: paddleocr 3.7.0, paddlepaddle 3.3.1, paddlex 3.7.2, numpy 2.3.5, Python 3.11.18 (same in the production image and the PoC image used here).

## 2. Experiments (reported separately, never merged)
| Exp. | Question | Systems | Input | Fields scored |
|---|---|---|---|---|
| **R-A** recogniser-only, annotated field bands | How well does each recogniser read the annotated field band? The band includes printed labels (for example "Pay", "or Bearer"), microprint, background text and slivers of neighbouring lines, at an extreme aspect ratio (about 15:1 for payee). See section 2a. | S0, S1, S2 | the 246 frozen M3.8 crops (82 images x date, amount figures, payee box; fixed padding rule; hashed) | date and amount figures (exact, CER); payee by CER and presence only (amount words has no box) |
| **R-B** recogniser-only, shared detections | Same detections, only the recogniser changes | S0, S1, S2 | the frozen M3.8 B0 polygons (v5 detector output, 82 images, hashed) cut with the unchanged `hybrid_ocr` crop code | payee, amount figures, amount words, date; cheque number (82) |
| **F** full pipeline | What does each complete pipeline produce end to end? | S0, S1, S3 | the 82 dev images, TIFF passed by path, PaddleOCR pipeline settings exactly as `ai-service/app/ocr/engine.py` | the same five fields |
Differences that must be reported with every result:
- R-B uses the saved polygons (detector parameters of the M3.8 hybrid runs) and the hybrid crop code; F uses PaddleOCR's own pipeline internals. S0 appears in both, so S0(R-B) versus S0(F) measures the pipeline-implementation effect.
- In F the detector differs between S3 and S0/S1 by design. S3 versus S0 therefore confounds detector and recogniser and cannot attribute a difference to either. S3 versus S2 (same recogniser) is a partial contrast, confounded by pipeline code.
- Detector and recogniser behaviour (line grouping, number of regions found) are recorded per run.

## 2a. What the payee band contains, and what supports each statement
The sources of evidence are different and are kept apart:
- **Visual inspection of four frozen crops** (one each from the Syndicate, ICICI, Canara and Axis cheques: `083655_name.png`, `100828_name.png`, `120611_name.png`, `309061_name.png`). Each shows the handwritten payee name together with the printed "Pay" label (ICICI also a Hindi "अदा करें"), printed "or Bearer" or "OR BEARER / या धारक को", the bank's microprint line, background watermark text, and slivers of neighbouring lines at the top and bottom edges. This is an inspection of four crops, not a statement about every crop.
- **Measured across all 82 development annotations** (`cheque_annotations.csv`, coordinates only): the payee box is 94% to 98% of the image width (median 96%) and a median of 11% of the image height; the frozen crops are about 2,300 x 154 pixels (median).
- **Measured on the existing M3.8 outputs (counts, no new OCR):** payee crop reads whose normalised text begins with "pay": 53 of 82 (English reference), 71 of 82 (v6 Small), 69 of 82 (v6 Medium); reads containing "bearer" or the word "order": 8, 13 and 14 of 82. In the M3.8 R-B detections (English reference reads, 82 images): a line that is exactly "pay" in 76 images; "pay" merged with name text on one line (a line beginning "pay " longer than 8 characters) in 1 image; a line containing "bearer" or exactly "or order" in 82 images.
- **Counting definitions** (used again by the harness): normalised text = lower-case letters only, whitespace collapsed; "begins with pay" = normalised text starts with `pay`; "contains bearer or order" = `bearer` in the text or the word `order` present; "merged" = a line starting with `pay ` and longer than 8 characters; "lone pay" = a line equal to `pay`.
- **Observed M3.8 results (not predictions), English reference / v6 Small / v6 Medium:** Arm A (annotated bands) payee exact 0 of 35 for all three; Arm B (shared detections, production extractor) payee exact 4, 5 and 3 of 35; Arm C (full pipelines of v6 Small and v6 Medium) payee exact 11 and 8 of 35.

## 3. Inputs and eligibility
- **Images:** only the 82 development images of `proposed_split.json` (formally frozen); scoring on the 40 selected labelled images; the other 42 only for the cheque-number regression and the determinism check. Every script asserts each file opened is in the dev list and not in the sealed list.
- **Labels:** `dev40_ground_truth.csv`, user-reviewed (hash in the manifest). Fields containing `?`, `[none]` or `[?]` are excluded field by field. Expected scorable n: payee 35, amount figures 38, amount words 32, date 40. A different n stops the run.
- **Cheque number (printed-text regression):** truth is the six-digit number in the filename (verified against the dataset's cheque-number column for all 112 images in M3.7); all 82 dev images.
- **Sealed 30 images:** never opened, listed, cropped, OCR'd or scored. No label, split, dataset or earlier experiment output is modified.
- **Warm-up:** one discarded call on `Cheque 083660.tif` (a dev image outside the 40).
- No synthetic images, no synthetic labels, no training or fine-tuning, no tuning on any result.

## 4. Metrics and statistics (frozen scoring code reused, not re-typed)
- The scorer extracts the functions `nt, dg, num, cer, best_cer, lines_of, yfrac, e2e, pres` by AST from `eval30_score.py` and the crop-level functions from `m38_score.py` (hash-pinned, checked before scoring). The production extractor `ai-service/app/ocr/extract.py` is imported unchanged.
- **R-A (per crop):** date and amount exact = digit string equals the label; CER = digit edit distance (date, amount) or the frozen semi-global CER (payee); presence. **Payee exact match is excluded from the primary evaluation in R-A and is not reported as a result,** because the payee crop mixes printed and handwritten content (section 2a), so comparing the recognised string with the handwritten-only label is not a like-for-like measurement. The only observation on record is the M3.8 result of 0 of 35 for all three recognisers. Payee in R-A is scored by the frozen semi-global CER and presence only, as a relative comparison on this crop type. Diagnostic (descriptive): the number of payee crop reads that begin with the printed label "pay" (definition in section 2a).
- **Payee in R-B and F:** payee exact there is the production extractor's output, so the printed label does not enter the comparison in the same way (section 2a gives the supporting measurements). Diagnostic for every system and experiment: the number of images with a "merged" line (definition in section 2a: a line starting with `pay ` and longer than 8 characters), so that a detector that merges the label with the name is visible.
- **R-B and F (per image):** E2E exact (production extractor output equals the label), presence in the body band, best-window CER and count with CER <= 0.2 (payee, amount words), cheque number exact and presence.
- **Counts reported:** exact matches with Wilson 95% intervals, scorable n, exclusions, failures, regions found, empty outputs.
- **Paired comparison:** exact McNemar on items scorable in both systems; paired CER differences with a bootstrap 95% interval (seed 20261202, 10,000 resamples). Descriptive, no thresholds invented.
- **Pre-registered primary contrasts (8):** for each of payee, amount figures, amount words and date: S2 versus S0 on R-B (E2E exact), and S3 versus S0 on F (E2E exact). Regression contrast: cheque number for S2 and S3 versus S0. All other comparisons are secondary. No multiplicity adjustment is applied; the number of comparisons is stated and a Bonferroni reference level (0.05/8) is shown for context only.
- **Processing time and memory:** load time; wall-clock and CPU time per crop and per image (mean, median, p95, max); peak process memory (`ru_maxrss`) and the container's cgroup `memory.peak`; out-of-memory status from `docker inspect`. Host pauses seen in M3.8 are why both wall-clock and CPU time are recorded.

## 5. Execution procedure (after approval; each stage needs your explicit go-ahead)
1. **Harness (not built yet).** Write `ocr-poc/scripts/dualocr_run.py`, `dualocr_score.py` and `run_dualocr.sh`; run only a dry run and a label-free plumbing self-test; hash them into `HARNESS_FREEZE.json` and set them read-only.
2. **Preflight (no OCR).** Re-verify every hash in `MANIFEST.json`; assert the dev-only and sealed-exclusion rules; assert the expected n per field; confirm the output folder is empty.
3. **Containers.** One experimental container per run, from the PoC image (never the production container): `--network none --memory 3g --memory-swap 3g`, 2 threads, oneDNN off, one run at a time. Weights, images, saved crops and polygons, split and annotation file are mounted read-only; the ground truth is mounted only in the scorer container. Raw outputs go to `C:\Users\aksha\datasets\idrbt-dualocr` (outside OneDrive, write-once, read-only afterwards). Numbers-only run summaries go to `ocr-poc/results/dual_ocr/`.
4. **Run order:** R-A (S0, S1, S2), then R-B (S0, S1, S2), then F (S0, S1, S3). Stop at the first failure and report; no silent rerun or setting change.
5. **Determinism and reproducibility check.** Normalised outputs of S1 and S2 on R-A and R-B are compared with the preserved M3.8 raw outputs (hashes in the manifest). Any difference is reported, not corrected.
6. **Scoring once**, after all runs finish, in a separate container; write `RESULTS.md` from `RESULTS_TEMPLATE.md` and a numbers-only JSON.
7. **Verification:** the sealed 30, dataset, split, labels and existing outputs unchanged (hashes re-checked); the production stack untouched and still healthy.

## 6. Data protection
Local and offline only; no external OCR or image transfer; raw text outside OneDrive and out of logs; logs carry counts and codes only; no ground truth in any OCR container; the sealed set and all frozen files read-only.

## 7. Resource limits
Separate container, maximum 3 GB, measured peak and time. The production AI container is not rebuilt, restarted or modified, and the experimental model is not loaded into it.

## 8. Limitations
- Labels already used for model selection (M3.8); n of 32 to 40 per field; single-reviewer labels; unresolved `?` fields excluded (possibly the hardest cases).
- One dataset family (IDRBT); its terms for commercial use are not cleared.
- Crop and polygon inputs come from M3.8 code paths that differ from PaddleOCR's internal pipeline (section 2).
- S3 cannot separate detector from recogniser effects; baselines were not run with identical detector parameters across R-B and F.
- Timing comes from a shared workstation; relative cost only.
- Recogniser-only results do not predict full-pipeline behaviour and vice versa.
- R-A payee crops are full-width bands that mix printed and handwritten content at about a 15:1 aspect ratio. R-A payee results (CER and presence) show relative behaviour on that crop type only and carry no payee conclusion; payee conclusions rest on R-B and F.
- No handwritten/printed classifier exists; "handwriting path" lines are selected by position only (body band), not by type.

## 9. Acceptance criteria
**A. Run validity (all must hold, otherwise the run is reported as invalid):** every hash verified; no sealed-set access; expected n per field; zero silent failures (every failure reported); no out-of-memory kill at 3 GB; outputs complete for all systems and experiments; determinism check reported; scoring run once.
**B. Criteria for recommending a follow-up study (descriptive and project-internal, not production acceptance):** for a given field, S2 or S3 has more paired exact matches than S0, the paired CER interval excludes zero in its favour, cheque-number accuracy does not regress against S0, and peak memory stays under the 3 GB limit with time per image reported. The criterion is applied to the primary contrasts (R-B or F); R-A is never used for it. Meeting B only justifies evaluation on fresh held-out data; it never justifies integration.
**C. Not accepted by this protocol:** any statement of 95% accuracy, independent improvement, or production readiness.

## 10. Change control
Any change to this protocol, the manifest, the systems, fields, inputs or scoring is a new version (DUALOCR-3). The files listed in `FREEZE.json` are read-only. DUALOCR-1 is kept unchanged and read-only as the superseded version.

## 11. Deliverables
`PROTOCOL.md` (this file), `MANIFEST.json` (models, scripts, data, inputs with SHA-256), `RESULTS_TEMPLATE.md`, `FREEZE.json` (hashes of these three).

## 12. Changes from DUALOCR-1 (documentation only; systems, inputs, metrics, comparisons and procedure are otherwise identical)
1. Section 2, R-A row: the question describes the annotated field band (printed labels, microprint, background text, slivers, extreme aspect ratio) instead of an "isolated field"; fields scored restated (payee by CER and presence only).
2. Section 4, R-A: payee exact match removed from the primary evaluation and from reporting; replaced by CER, presence and a diagnostic count of reads beginning with the printed label; the M3.8 observation of 0 of 35 is recorded as an observation, not a guarantee.
3. Section 4, new bullet: payee in R-B and F, with the merge diagnostic.
4. New section 2a: separates the four visually inspected crops from the measurements over all 82 annotations and from the counts on existing M3.8 outputs, with the counting definitions.
5. Section 8: new limitation on R-A payee crops.
6. Section 9B: the follow-up criterion is applied to the primary contrasts (R-B or F); R-A is never used for it.
7. `RESULTS_TEMPLATE.md` and `MANIFEST.json`: R-A table gains payee CER and the label-start count; R-B and F tables gain the merge diagnostic; the manifest names DUALOCR-2 and records the DUALOCR-1 hashes. Section 10 now names DUALOCR-3 as the next version.
