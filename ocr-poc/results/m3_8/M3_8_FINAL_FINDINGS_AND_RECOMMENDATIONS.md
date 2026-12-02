# M3.8 final findings and recommendations: PP-OCRv6 candidates vs PP-OCRv5 English Mobile

Protocol M3.8-1 (frozen 2026-11-29). Development split only. Numbers only: no cheque text, labels or recognised values appear here. Every figure was checked against `m38_results.json`, `m38_results_A_B_final.json` and the run summaries (section 15).
**This report does not recommend any production change.**

## 1. Executive summary
- We compared the PP-OCRv6 small and medium recognisers (and, in Arm C, their own detectors) with the PP-OCRv5 English Mobile recogniser on the 82-image development split, in three separate experiments: A (recogniser only on fixed annotated crops), B (full page, identical detections, only the recogniser changes) and C (complete v6 detector + recogniser pipelines). Field accuracy was scored on 40 user-reviewed labelled development images (32 to 40 scorable per field).
- **No PP-OCRv6 configuration was clearly better than English Mobile.** Exact-match accuracy on handwritten fields stayed low everywhere. The best exact-match counts were payee 11/35 (Arm C v6 small), amount figures 12/38 (Arm A crops), amount words 1/32 (Arm B), date 25/40 (Arm B v6 medium).
- The **only** significant exact-match gain in the study is v6 small (Arm C) on payee: 11 vs 4 exact for the English Mobile baseline, seven gained and none lost, McNemar p = 0.016. It is one result among about 20 comparisons and is a **lead for further study, not a finding**. The same pipeline was significantly worse on amount-words CER (+0.160, interval 0.061 to 0.259) and had lower date exact counts (13 vs 20, not significant).
- v6 medium costs far more: 46.4 s per image and 2,818 MB peak (of a 3,072 MB cap) in Arm C, for no consistent gain.
- Both v6 pipelines read the printed cheque number on all 82 images (82/82; baseline 79/82; p = 0.25).
- **The 95% OCR accuracy target has not been demonstrated, and nothing here approaches it for handwritten fields.**
- **Recommendation:** keep PP-OCRv5 Mobile in production; do not integrate v6 small or medium; keep all M3.8 work development-only; treat v6 small payee behaviour as a research lead needing a separately approved evaluation on fresh data (sections 12 and 13).

## 2. Objective and scope
Objective: shortlist, on development data only, whether PP-OCRv6 small or medium recognition is worth further validation against the PP-OCRv5 English Mobile recogniser for handwritten cheque fields.
In scope: 82 IDRBT development images (30 sealed test images excluded), 40 labelled; three arms; descriptive statistics.
Out of scope and not done: any use of the sealed 30-image test set; training or fine-tuning; tuning on results; external OCR services; production code, model, dependency, threshold or configuration changes; integration of any model; fraud scoring (OCR confidence is data quality and is never a fraud probability).

## 3. Experimental design
Common conditions: PoC image (paddleocr 3.7.0, paddlepaddle 3.3.1, paddlex 3.7.2, unchanged), CPU, 2 threads, `enable_mkldnn=False`, offline containers (`--network none`, 3 GB, no swap), one discarded warm-up on a development item, fixed order, no new packages. v6 weights are the official Paddle-format files (Apache-2.0), downloaded once and checksummed (section 15).
| Arm | What changes | Input | Scored fields |
|---|---|---|---|
| **A** | recogniser only: en_mobile (baseline), v6 small, v6 medium | 246 fixed lossless crops (date, amount, payee boxes of the 82 images; padding `max(4, round(0.15 x box height))` px, hashed before any run) | date, amount figures, payee |
| **B** | recogniser only, full page: the shared v5 mobile detector ran once (B0) and its 2,937 saved polygons were cut into the **same crops** for all three recognisers | 82 full pages | payee, amount figures, amount words, date (production extractor and presence/CER), cheque number (all 82) |
| **C** | detector **and** recogniser: v6 small det + rec, v6 medium det + rec, each with its own detector | 82 full pages | same as B; baseline for pairing is Arm B en_mobile |
Because B uses identical detections, any B difference is a recogniser difference. In C each pipeline uses its own detector and recogniser, so **detector and recogniser effects cannot be separated**. The remaining combination (a v6 detector feeding the v5 English Mobile recogniser) was not run.
Scoring (frozen, reused unchanged from eval30 by code extraction): E2E = production extractor output exactly equals the label after eval30 normalisation; PRES = label text present in the OCR output (body band y 3 to 60%; same as full page for these fields); CER = eval30 best-window edit distance for payee and words; Wilson 95% intervals; exact McNemar on paired items; bootstrap 95% interval (seed 20261201, 10,000 resamples) for paired CER differences; no thresholds.

## 4. Dataset and ground-truth limitations
- Labels: `dev40_ground_truth.csv` (SHA-256 section 15), 40 development images, an AI-assisted visual draft that the user reviewed and confirmed. Single reviewer; no independent second reading. Reviewed values were preserved exactly (spelling, no reconciliation).
- **Excluded, not guessed:** fields with unresolved `?` characters were excluded field by field: payee 5, amount figures 2, amount words 8, date 0. Scorable n = 35 (payee), 38 (figures), 32 (words), 40 (date). Two cheques have amount figures and words that disagree as written; each field is scored against its own label, with no reconciliation.
- The other 42 development images were used only for the cheque-number regression (truth = the number in the filename, verified against the dataset's cheque-number column for all 112 images in M3.7) and for label-free agreement diagnostics.
- With 32 to 40 scorable examples, a single image moves a field by 2.5 to 3 percentage points and intervals are wide (for example date exact 15/40 has a 95% interval of 24 to 53%).
- Date boxes are comb boxes, so crop-level date reads are short (Arm A). The payee crop also contains printed text, so Arm A payee exact match is structurally 0/35 for every recogniser and only CER and presence are informative there. Amount words have no annotated box and are scored only in Arms B and C.
- Data provenance: IDRBT images are used for development evaluation only. **Whether IDRBT's terms permit any commercial use has not been established; commercial dataset rights are not cleared.** No synthetic or derived cheque images were used.
- No model training or tuning used these labels. The development labels are now spent for model-selection purposes; any claim about a chosen model needs fresh held-out data.

## 5. Arm A results (crop level; 246 crops; labelled n: date 40, amount 38, payee 35)
| Recogniser | Date exact | Amount exact | Amount present | Payee exact | Payee present | Mean CER date / amount / payee |
|---|---|---|---|---|---|---|
| en_mobile (baseline) | 3/40 | 12/38 | 17/38 | 0/35 | 4/35 | 0.447 / 0.184 / 0.194 |
| v6_small | 1/40 | 7/38 | 19/38 | 0/35 | 1/35 | 0.656 / 0.208 / 0.227 |
| v6_medium | 6/40 | 12/38 | 22/38 | 0/35 | 7/35 | 0.594 / 0.174 / 0.136 |
Paired vs en_mobile: no exact-match difference significant (McNemar p >= 0.23). Date CER is worse for both v6 models: small +0.209 [0.113, 0.300], medium +0.147 [0.050, 0.247]. Payee CER for medium -0.058 [-0.131, 0.004] (includes zero). Agreement: only 5 of 246 crops read identically by each v6 model and en_mobile (mean CER between systems 0.658 small, 0.836 medium), driven by short date reads and printed text in payee crops. No failures; 0.37 to 0.60 s per crop; peak 470 to 598 MB.

## 6. Arm B results (identical detections; 82 images; labelled n as above)
| Recogniser | Payee E2E / present | Figures E2E / present | Words E2E / present | Date E2E | Cheque no. (82) | CER payee / words |
|---|---|---|---|---|---|---|
| en_mobile | 4 / 12 | 4 / 29 | 1 / 5 | 20 | 79 | 0.117 / 0.234 |
| v6_small | 5 / 12 | 4 / 29 | 0 / 6 | 20 | 82 | 0.106 / 0.214 |
| v6_medium | 3 / 10 | 4 / 28 | 1 / 6 | 25 | 82 | 0.101 / 0.195 |
Paired vs en_mobile: the only significant difference is amount-words CER, lower for both v6 models (medium -0.039 [-0.060, -0.018]; small -0.020 [-0.035, -0.004]). Exact words match remains 0 to 1 of 32. Largest other difference: v6_medium date E2E +6/-1 (p = 0.125). Cheque number 82/82 vs 79/82 (p = 0.25). Payee CER differences include zero. Presence is far above exact match for amount figures (28 to 29 of 38 vs 4 of 38), consistent with losses in extraction rules, not only in recognition; this experiment does not separate the two causes.

## 7. Arm C results (complete v6 pipelines; 82 images, 0 failures)
| Metric | v6 small | v6 medium |
|---|---|---|
| Regions found (Arm B/v5 detector: 2,937) | 2,878 | 2,541 |
| Payee exact (E2E) / present | 11/35 / 13/35 | 8/35 / 10/35 |
| Amount figures exact / present | 9/38 / 28/38 | 5/38 / 31/38 |
| Amount words exact / present | 0/32 / 2/32 | 0/32 / 5/32 |
| Date exact | 13/40 | 15/40 |
| Cheque number exact | 82/82 | 82/82 |
| Payee CER (band) | 0.160 | 0.122 |
| Amount-words CER (band) | 0.394 | 0.233 |
Wilson 95% intervals for exact match: payee 0.19 to 0.48 (small), 0.12 to 0.39 (medium); figures 0.13 to 0.39 and 0.06 to 0.27; date 0.20 to 0.48 and 0.24 to 0.53; words 0.00 to 0.11 for both.
Paired against Arm B en_mobile (same 82 images):
- v6_small: payee E2E 11 vs 4, seven gained and none lost, **p = 0.016 (the only significant exact-match gain)**; figures +8/-3 (p = 0.23); date -11/+4 (p = 0.12); amount-words CER **+0.160 [0.061, 0.259] (significantly worse)**; payee CER +0.043 [-0.031, 0.118]; cheque number 82 vs 79 (p = 0.25).
- v6_medium: payee 8 vs 4 (+4/-0, p = 0.125); figures +5/-4 (p = 1.0); date -10/+5 (p = 0.30); amount-words CER -0.001 [-0.055, 0.056] (level); payee CER +0.006 [-0.045, 0.063]; cheque number 82 vs 79 (p = 0.25).
Both v6 pipelines found fewer regions than the v5 detector (2,878 and 2,541 vs 2,937), which changes line grouping and therefore what the extractor receives.

## 8. Cross-arm comparison
Arm A (crops, no extractor, three fields) and Arms B/C (full page, production extractor, five fields) use **different evaluation methods and are not directly comparable**; the table is for orientation only.
| Field | A exact (en / small / medium) | B E2E (en / small / medium) | C E2E (small / medium) |
|---|---|---|---|
| Payee (35) | 0 / 0 / 0 (structural) | 4 / 5 / 3 | 11 / 8 |
| Amount figures (38) | 12 / 7 / 12 | 4 / 4 / 4 | 9 / 5 |
| Amount words (32) | not scored | 1 / 0 / 1 | 0 / 0 |
| Date (40) | 3 / 1 / 6 | 20 / 20 / 25 | 13 / 15 |
| Cheque number (82) | not scored | 79 / 82 / 82 | 82 / 82 |
Patterns: (1) with the detector held fixed (B) the v6 recognisers are similar to or slightly better than en_mobile; (2) letting v6 use its own detector (C) helps payee for v6 small but hurts dates and, for v6 small, amount-words CER; (3) dates are read far less often at crop level (A: 1 to 6 of 40) than on full pages (B: 20 to 25 of 40), consistent with comb-box crops being hard to read in isolation, although the methods differ. A reasonable reading is that line detection and grouping, not recognition alone, drive several full-page differences, but the design cannot prove this.

## 9. Statistical significance and limitations
- Significant results (exact McNemar or bootstrap interval excluding zero): Arm B amount-words CER lower for both v6 models; Arm A date CER worse for both v6 models; Arm C v6 small amount-words CER worse; Arm C v6 small payee E2E +7/-0 (p = 0.016). Everything else is not significant.
- About 20 paired comparisons were examined with no multiplicity correction, so one p near 0.016 is not strong evidence. It needs replication on fresh data.
- n = 32 to 40 per field; the intervals on exact-match rates span 20 to 30 percentage points. "Not significant" means "not distinguishable at this sample size", not "equal".
- Single reviewer labels, a development subset, one detector family for Arms A and B, TIFF images passed by file path, and exclusion of `?` fields (which may be the hardest cases and so flatter all systems).
- Descriptive only: no accuracy, detection-rate or generalisation claim, and no inference to cheques outside this dataset.
- Run-time measurements came from a shared workstation that was paused or under memory pressure at times; see section 10.

## 10. Runtime and memory comparison
| Run | Mean s/img (or per crop) | p95 | Load (s) | Peak RSS (MB) |
|---|---|---|---|---|
| A en_mobile / v6 small / v6 medium (per crop) | 0.60 / 0.48 / 0.37 | 1.93 / 1.46 / 0.64 | 5.4 / 33.9 (first load) / 5.5 | 470 / 536 / 598 |
| B0 v5 mobile detector (82 images) | 3.48 | 4.88 | 2.8 | 1,321 |
| B en_mobile / v6 small / v6 medium recogniser | 6.16 / 2.94 / 8.16 | 13.3 / 8.3 / 18.7 | 1.8 / 3.6 / 8.9 | 541 / 675 / 770 |
| C v6 small pipeline | 10.15 | 17.4 | 4.3 | 1,615 |
| C v6 medium pipeline | 46.37 | 65.5 | 8.8 | 2,818 of 3,072 |
- **Correction to the Arm C summary issued earlier in this study:** the "about 1.6x" and "7x" time ratios quoted there compared Arm C pipelines with the Arm B recogniser time alone. Arm B ran the shared detector in a separate step (3.48 s/image), so a comparable English Mobile pipeline estimate is 6.16 + 3.48 = about 9.6 s per image. On that basis v6 small (10.2 s) is about **1.1x** and v6 medium (46.4 s) about **4.8x**. This is an estimate: the English Mobile detector and recogniser were not run together as one process on these 82 images, so no measured end-to-end figure or combined peak memory exists (the detector process peaked at 1,321 MB; the recogniser process at 541 MB). The earlier summary file `ARM_C_REPORT.md` is read-only and still contains the older ratios; this section supersedes them.
- v6 medium used 2,818 MB of the 3,072 MB cap, leaving little headroom. v6 small used 1,615 MB.
- **Host pauses:** the machine paused for long periods during the v6 medium run (no output for roughly an hour). The per-image timers do not appear to include those pauses (longest image 81.7 s), but the latency figures are from a shared, memory-pressured workstation and are indicative of relative cost only, not production latency.

## 11. Key findings
1. No PP-OCRv6 configuration is clearly better than English Mobile across fields; results are mixed and mostly not significant.
2. With identical detections (Arm B), v6 recognisers are similar or slightly better on amount-words CER and no worse on cheque number; exact-match handwriting is unchanged.
3. Full v6 pipelines (Arm C) change outcomes mainly through detection and line grouping: payee improved for v6 small, date and amount words worsened.
4. v6 small payee 11/35 vs 4/35 (p = 0.016) is the single significant exact-match gain and is a research lead only.
5. v6 medium is expensive (46.4 s per image, 2.8 GB) with no consistent gain.
6. Cheque-number reading (printed) was 82/82 for both v6 pipelines vs 79/82 for the baseline (not significant).
7. For all systems, text is often present in the output when the extracted field is wrong (for example amount figures present 28 to 31 of 38 vs exact 4 to 9), so extraction rules, not only recognition, limit exact-match accuracy.
8. Handwritten exact-match accuracy remains far below any reasonable target. The 95% OCR accuracy target has not been demonstrated.

## 12. Recommendations
1. **Keep PP-OCRv5 Mobile as the production OCR engine.** Change nothing in production code, model files, dependencies, thresholds or configuration.
2. **Do not integrate PP-OCRv6 small or medium now,** and do not treat English Mobile as approved either (its candidate status from the sealed-test study stands unchanged).
3. **v6 small payee behaviour is a research lead.** A follow-up needs separate approval, a pre-registered protocol and fresh held-out data (not the 40 labelled or the sealed 30 images); it should include the missing detector-by-recogniser combinations to separate detector and recogniser effects, and multiplicity-aware reporting.
4. **Avoid v6 medium** for current production consideration given its runtime and memory.
5. Keep all M3.8 experiments development-only; keep raw outputs and result files read-only.
6. Next effort should target **field extraction**, which the presence-versus-exact gaps point to (amount figures, payee, amount words): diagnose recognition versus extraction failures on development data, then change rules only with a fresh held-out confirmation.
7. Collect more consented, labelled real cheques with a second independent reader, and resolve dataset licensing before any commercial use.

## 13. Production integration decision
**No production integration is recommended.** Basis: no consistent improvement, one non-replicated significant gain among about 20 comparisons, a significant loss in v6 small amount-words CER, higher cost for v6 medium, a small and imperfectly labelled development sample, and no held-out confirmation. English Mobile and v6 small remain candidates for further validation only. Any adoption needs a new approved plan, fresh data, and explicit approval.

## 14. Risks and follow-up work
- Over-reading a single p = 0.016; label noise from a single reviewer; development labels now used for selection; excluded `?` fields may hide hard cases.
- Generic or vendor benchmark scores are not evidence for these cheques and were not used.
- Unresolved dataset licensing; no encryption or retention policy for stored OCR text in production (compliance prerequisite).
- Shared-workstation timing noise; no measured end-to-end English Mobile pipeline on these 82 images.
- Follow-up candidates (each needs approval): factorial detector-by-recogniser study on fresh data; extraction-rule diagnosis on development data; larger labelled set with a second reader; end-to-end latency and memory measurement of the exact production configuration on production-like hardware.

## 15. Reproducibility, file hashes and evidence references
Scope statements: the sealed 30-image test set was not accessed; no production code, model or configuration was changed; nothing was integrated; raw outputs and result files are read-only. **The scorer was accidentally run twice on identical inputs** during the Arm C scoring command; it is deterministic and produced identical results, and the second run is not an independent replication.
Evidence files (`ocr-poc/results/m3_8/` unless stated): `M3.8-1_PROTOCOL.md`, `m38_config.json`, `FROZEN_HASHES.json`, `crops_manifest.json`, `m38_results.json` (all arms), `m38_results_A_B_final.json` (Arm A/B results preserved before Arm C scoring; A/B content verified identical), `ARM_A_RESULTS.md`, `ARM_C_REPORT.md`, `run_A_*.json`, `run_B*.json`, `run_C_*.json`, run logs `run_log_*.txt`. Raw outputs: `C:\Users\aksha\datasets\idrbt-m38\` (outside OneDrive).
| Artefact | SHA-256 |
|---|---|
| Arm C v6 small output `C_v6_small.jsonl` | `10b07c18234d489771a934936882d2e74bb3dbde574ea8362864e7fe40dd4979` |
| Arm C v6 medium output `C_v6_medium.jsonl` | `80477d3952d6f598352ffa0235b8009a7c23c5b259fa2815ce11cf35a2369400` |
| `A_en_mobile.jsonl` | `359f2bc0afe62a309e860b8b5b9aff0207d2fe33a79734317a668693f2c3dca8` |
| `A_v6_small.jsonl` | `9921d6747045a9f31449c6fa1d117ebdb6027ba8a2b342893de89ee0eeed16b3` |
| `A_v6_medium.jsonl` | `fb4b9a720aa2aac0fa68b19421ceb508932ca55f117db47257c2772b8dd41f60` |
| `B_polygons.jsonl` (B0 detector output) | `6db8d37a6f10f3c1609bd7f212e9aaacbdc2e2f0210131309dd0ab962ac4afcd` |
| `B_en_mobile.jsonl` | `7a1e78baa171210e5a73b12b0ef7890ca2d81f7320cc2638e3aff20cd652dba8` |
| `B_v6_small.jsonl` | `812e5a94614f24d9255843e3181b7acc75479a0d024288c54235f258a6cf459f` |
| `B_v6_medium.jsonl` | `506a373ef643d68ad2f50e0ff4aa537a15f4857d05a6e59de2028e2d86098fd6` |
| `m38_results.json` | `2245d74c0bf31b5e89bd687696fe442a60c114148587c8213b33d2890fde6687` |
| `m38_results_A_B_final.json` | `9f267b37ac30c1f0a4a3af66a6683907d6ad22a51b268ea0520ec6e0630bbfba` |
| `crops_manifest.json` | `060e430ed1a45ba2744b6cfd2f64252ea04704b37d16ea9304aed2bbda00ae22` |
| `M3.8-1_PROTOCOL.md` | `259fd0e2e1b7e28f526d77abca3394b73bded541bf9cefd7761f4ed2f27c0672` |
| `FROZEN_HASHES.json` | `011abc406cdbd241d62c70f8186237f20ed181ca269446a2af0b428c9e4ff3f1` |
| `m38_config.json` | `f635966270099de4f9adc484831426b132b6c7232677dda64a823898cef6b61f` |
| `run_C_v6_small.json` / `run_C_v6_medium.json` | `cb74c5e7d91ad63638d27fd65ac91b5e49b89dc55d3772c3c909e78d0f9a880d` / `6d7c59564ef7ce6cd169212e73d840b5b06e7f024434a165158e5f70cd32e040` |
| `dev40_ground_truth.csv` | `db6acfcd97607b8f64bd1e423041e263b8a91fea134d1ea89d08cb19b7d022eb` |
| `proposed_split.json` (formally frozen by `SPLIT_FREEZE.json`) | `d1d5a49e521e057b782987aa3307908604077db1dbcebfbdc41fe9d3185fb986` |
| `m38_common.py` / `m38_run.py` / `m38_score.py` / `run_m38.sh` | `4f012c775bd0fd19857e2529507a4e0bc9080fac6d9773d7d5af0cb2df16c388` / `4c8429ccbf9e0ff595ee80cdef567a730151faa23162127b2ae3c2ff74fc0542` / `6cd3ff8d21cd3614c0bbb8c8ecae3b18798d1a669652778af491062c6f64b500` / `e86650f4a733ec47e7b3dce85bb8e7bb22023e0fb9afab8477629c2cbf9fff08` |
| `eval30_score.py` (scoring functions reused by extraction) | `b43a1e8e8e93fff4f1f9b4dbbc013a660f2453971bfa43426254830564f05f39` |
v6 model weights (`inference.pdiparams`, official Hugging Face `PaddlePaddle/<name>`, Apache-2.0, commit pinned): small rec `bd619643ac…` / `406e1e689c9a7fbb04178007a3fe10cf852afe7bf8bb3bc6dbb9d532b13bd907`; medium rec `e5a92bcbc5…` / `1b01c79a914587933f615569e75de54f2e638ebb5d3f3b3c1b38c24ede8c7319`; small det `106c97591b…` / `5043d4ccc8d63402ccea8feefcee4db57077431a873e78d2191836a178a492da`; medium det `8e0f56fb2e…` / `85218d2e3d98f5a21c58b4220627be923a97aee5db3cc71f39536ab31ac53960`.
