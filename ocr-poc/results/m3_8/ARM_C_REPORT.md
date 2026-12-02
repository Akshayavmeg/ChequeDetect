# M3.8-1 Arm C report (full PP-OCRv6 pipelines) and comparison with Arms A and B
Development split only (82 images; field scoring on the 40 labelled images; `?` fields excluded: payee n=35, amount n=38, words n=32, date n=40). Frozen protocol M3.8-1. Numbers only. Descriptive; nothing is approved for integration.

## Runs
| Run | Detector + recogniser | Images | Failures | Regions | Mean s/img | p95 | Load s | Peak RSS MB |
|---|---|---|---|---|---|---|---|---|
| C v6_small | v6 small det + small rec | 82 | 0 | 2,878 | 10.2 | 17.4 | 4.3 | 1,615 |
| C v6_medium | v6 medium det + medium rec | 82 | 0 | 2,541 | 46.4 | 65.5 | 8.8 | 2,818 of 3,072 cap |
(For reference, Arm B: B0 v5 detector 3.5 s/img, 1,321 MB; en_mobile 6.2 s, 541 MB; v6_small 2.9 s, 675 MB; v6_medium 8.2 s, 770 MB, all on the same 2,937 detected regions.) Latencies are in-container wall-clock; the host paused for long periods during the v6_medium run, which the per-image timer does not appear to include (max 81.7 s).
Hashes: `C_v6_small.jsonl` 10b07c18234d489771a934936882d2e74bb3dbde574ea8362864e7fe40dd4979; `C_v6_medium.jsonl` 80477d3952d6f598352ffa0235b8009a7c23c5b259fa2815ce11cf35a2369400; `m38_results.json` starts 2245d74c; Arm A/B results preserved in `m38_results_A_B_final.json`. All raw files read-only; outputs cover the 82 dev images in split order, none from the sealed test set.

## Arm C results (E2E exact / presence in body band; Wilson 95% for E2E)
| Field | C v6_small | C v6_medium |
|---|---|---|
| Payee (35) | 11 / 13 [0.19, 0.48] | 8 / 10 [0.12, 0.39] |
| Amount figures (38) | 9 / 28 [0.13, 0.39] | 5 / 31 [0.06, 0.27] |
| Amount words (32) | 0 / 2 | 0 / 5 |
| Date (40) | 13 / 13 [0.20, 0.48] | 15 / 15 [0.24, 0.53] |
| Cheque number (82) | 82 / 82 | 82 / 82 |
Mean CER (band): payee 0.160 / 0.122; amount words 0.394 / 0.233.

## Comparison across arms (same fields; A is crop-level, B/C full page)
| Field | A en / small / medium (exact) | B en / small / medium (E2E) | C small / medium (E2E) |
|---|---|---|---|
| Payee (35) | 0 / 0 / 0 (structural, see below) | 4 / 5 / 3 | 11 / 8 |
| Amount figures (38) | 12 / 7 / 12 | 4 / 4 / 4 | 9 / 5 |
| Amount words (32) | n/a | 1 / 0 / 1 | 0 / 0 |
| Date (40) | 3 / 1 / 6 | 20 / 20 / 25 | 13 / 15 |
| Words CER (band) | n/a | 0.234 / 0.214 / 0.195 | 0.394 / 0.233 |
| Payee CER (band) | A: 0.194 / 0.227 / 0.136 (crop) | 0.117 / 0.106 / 0.101 | 0.160 / 0.122 |
| Mean s per image | A: 0.6 / 0.5 / 0.4 per crop | 6.2 / 2.9 / 8.2 (+3.5 shared detector) | 10.2 / 46.4 |
| Peak RSS MB | 470 / 536 / 598 | 541 / 675 / 770 (detector run 1,321) | 1,615 / 2,818 |

## Paired comparison against Arm B en_mobile (same 82 images; exact McNemar; CER bootstrap)
- v6_small pipeline: payee E2E +7/-0 (p = 0.0156), the only significant exact-match gain in the study; amount E2E +8/-3 (p = 0.23); date E2E -11/+4 (p = 0.12, worse); amount-words CER +0.160 [0.061, 0.259] (significantly worse); payee CER +0.043 [-0.031, 0.118]. Cheque number 82/82 vs 79/82 (p = 0.25).
- v6_medium pipeline: payee E2E +4/-0 (p = 0.125); amount E2E +5/-4 (p = 1.0); date E2E -10/+5 (p = 0.30); amount-words CER -0.001 [-0.055, 0.056]; payee CER +0.006 [-0.045, 0.063]. Cheque number 82/82 (p = 0.25).

## What this shows
- Arm B isolates the recogniser (identical detections): v6 recognisers were similar to or slightly better than en_mobile on word CER, with no significant exact-match change except amount-words CER.
- Arm C changes the detector too: the v6 detectors found fewer regions (2,878 and 2,541 vs 2,937) and the full v6 pipelines read dates and amount words worse than Arm B, but payee better (v6_small 11/35 vs 4/35). Detector and recogniser effects cannot be separated within Arm C; the A/B/C pattern suggests the v6 detectors' line grouping, not the recognisers, changes extraction outcomes.
- Cost: v6_medium end to end is 46 s per image and 2.8 GB peak, 7x the English Mobile pipeline's time and close to the 3 GB cap; v6_small is 10 s and 1.6 GB, about 1.6x.
- Overall: no v6 configuration is clearly better across fields. Exact-match handwriting accuracy remains low everywhere (payee up to 11/35, amount figures up to 12/38 in crops, amount words 0-1/32). The 95% target remains undemonstrated.

## Limitations
n = 32-40 per field; many comparisons without multiplicity correction (the payee gain for v6_small is a single result among about 20 tests); Arm A payee exact match is structurally 0 because crops contain printed text; dev-set shortlisting only; Arm C confounds detector and recogniser; frozen scoring unchanged (the scorer was run twice on identical inputs, producing identical Arm A/B numbers; it is deterministic).
No model was tuned, trained or integrated; production code, OCR configuration and the sealed 30 images were not touched.
