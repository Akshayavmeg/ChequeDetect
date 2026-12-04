# DUALOCR-2 Addendum: literal application of Section 9B

**Status: exploratory only.** This addendum interprets results that already exist. It adds no new measurement and changes no result. `RESULTS.md`, `dualocr_results.json`, the raw outputs, the frozen protocol and the scoring code are unchanged. The only numerical sources are the frozen `PROTOCOL.md` and `dualocr_results.json` (resource figures are the run summaries it embeds).

**Limitation that governs everything below.** The 40 labelled development images were already used for model selection in M3.8. Nothing here is an independent improvement, a 95% accuracy claim or a statement of production readiness. Meeting Section 9B only justifies evaluation on fresh held-out data; it never justifies integration.

**Why this addendum exists.** An earlier chat summary of the results said R-B payee failed 9B because McNemar p = 0.25. That was wrong: 9B has no significance requirement. `RESULTS.md` itself contains no 9B verdict (its Section 8 acceptance review is empty), so nothing in it needs correcting. This addendum states the verdict.

## 1. Section 9B, verbatim

> B. Criteria for recommending a follow-up study (descriptive and project-internal, not production acceptance): for a given field, S2 or S3 has more paired exact matches than S0, the paired CER interval excludes zero in its favour, cheque-number accuracy does not regress against S0, and peak memory stays under the 3 GB limit with time per image reported. The criterion is applied to the primary contrasts (R-B or F); R-A is never used for it.

Four conditions, all required: **(1)** more paired exact matches than S0; **(2)** paired CER interval excludes zero in the candidate's favour (the candidate-minus-baseline difference is negative, with an interval entirely below zero); **(3)** cheque-number accuracy does not regress against S0; **(4)** peak memory under 3 GB with time per image reported.

## 2. Descriptive statistics are not 9B requirements

- 9B does not mention McNemar, p-values or statistical significance. Section 4 states that the paired comparison is "descriptive, no thresholds invented".
- The Bonferroni reference level (0.05/8 = 0.00625) is "shown for context only" (Section 4). It is not applied and is not a 9B criterion.
- McNemar p-values below are reported for completeness. They play no part in any verdict.
- Section 4 computes paired CER only for payee and amount words in R-B and F. For amount figures and date, only exact-match pairs exist. This limits what 9B can assess (Sections 5 and 6).

## 3. Payee

| | R-B, S2 vs S0 | F, S3 vs S0 |
|---|---|---|
| Exact matches (n = 35) | S2 5 vs S0 2 | S3 11 vs S0 2 |
| Only-baseline-right vs only-candidate-right | 0 vs 3 | 0 vs 9 |
| Paired CER difference, candidate minus baseline [bootstrap 95%] | **−0.0722 [−0.0971, −0.0487]** | **−0.0491 [−0.1138, +0.0183]** |
| Cheque number (n = 82) | S2 82 vs S0 76 | S3 82 vs S0 76 |
| Peak memory / time per image | 680 MB RSS, 464 MB cgroup; 4.30 s mean | 1624 MB RSS, 1409 MB cgroup; 13.80 s mean |
| (descriptive) McNemar p | 0.25 | 0.0039 |
| **9B verdict** | **MET: all four conditions** | **NOT MET: condition 2 fails** |

- **R-B payee (S2): meets 9B.** (1) 5 > 2. (2) The interval lies entirely below zero. (3) 82 ≥ 76. (4) 680 MB < 3 GB, time reported. The McNemar p of 0.25 does not enter the verdict.
- **F payee (S3): does not meet 9B.** Conditions 1, 3 and 4 hold, but the CER interval [−0.1138, +0.0183] includes zero, so condition 2 fails. This holds even though the exact-match split is 9 vs 0 and p = 0.0039.

## 4. Amount figures

| | R-B, S2 vs S0 | F, S3 vs S0 |
|---|---|---|
| Exact matches (n = 38) | S2 4 vs S0 4 | S3 9 vs S0 4 |
| Only-baseline-right vs only-candidate-right | 2 vs 2 | 1 vs 6 |
| Paired CER | not calculated | not calculated |
| (descriptive) McNemar p | 1.0 | 0.125 |
| **9B verdict** | **NOT MET:** condition 1 fails (4 is not more than 4) | **CANNOT BE FULLY ASSESSED** |

In F, an exact-match improvement is observed (9 vs 4; 6 candidate-only vs 1 baseline-only). Condition 2 cannot be evaluated because the frozen scoring computes paired CER for payee and amount words only. Conditions 3 (cheque number 82 vs 76) and 4 (Section 7) hold. No "met" or "not met" is claimed for F amount figures. Assessing them would need a new protocol version that defines amount-figure paired CER.

## 5. Date and amount words, applied literally

| Field | Contrast | Exact (S0 → candidate) | Only-baseline vs only-candidate | Paired CER [95%] | 9B |
|---|---|---|---|---|---|
| Amount words (n = 32) | R-B S2 vs S0 | 0 → 0 | 0 vs 0 | −0.1157 [−0.1417, −0.0904] | **NOT MET:** condition 1 fails (0 is not more than 0), although condition 2 would hold |
| Amount words (n = 32) | F S3 vs S0 | 0 → 0 | 0 vs 0 | +0.0490 [−0.0453, +0.1448] | **NOT MET:** conditions 1 and 2 fail |
| Date (n = 40) | R-B S2 vs S0 | 17 → 20 | 2 vs 5 | not calculated | **CANNOT BE FULLY ASSESSED:** condition 1 holds, condition 2 not evaluable |
| Date (n = 40) | F S3 vs S0 | 17 → 13 | 8 vs 4 | not calculated | **NOT MET:** condition 1 fails (13 < 17) |

(Descriptive McNemar p: words 1.0 and 1.0; date 0.4531 and 0.3877.)

Amount words: no system read a single amount-words field exactly in R-B or F except S1 (1 of 32), so there is no exact-match gain for S2 or S3.

## 6. Cheque-number regression (condition 3)

| System | R-B | F |
|---|---|---|
| S0 | 76/82 | 76/82 |
| S1 (secondary) | 79/82 | 77/82 |
| S2 | 82/82 | n/a |
| S3 | n/a | 82/82 |

Paired, S2 vs S0 (R-B): 0 baseline-only vs 6 candidate-only. Paired, S3 vs S0 (F): 0 vs 6. Neither candidate regresses against S0. (Descriptive McNemar p = 0.0312 for both.) The cheque-number regression is the pre-registered check, applied to all 82 development images, and condition 3 is met in both experiments.

## 7. Memory and processing time (condition 4)

| Run | Peak RSS (MB) | cgroup peak (MB) | Mean wall per item (s) | p95 (s) | Failures |
|---|---|---|---|---|---|
| R-B S0 | 642 | 427 | 5.22 | 10.46 | 0 |
| R-B S2 | 680 | 464 | 4.30 | 11.41 | 0 |
| F S0 | 1573 | 1364 | 16.06 | 29.93 | 0 |
| F S3 | 1624 | 1409 | 13.80 | 25.48 | 0 |

Every run, including R-A and S1, stayed below the 3 GB limit with no out-of-memory kill. Times come from a shared workstation and are relative only. Condition 4 holds for S2 and S3.

## 8. Summary of 9B applied literally

| Field | R-B (S2 vs S0) | F (S3 vs S0) |
|---|---|---|
| Payee | **Met** | Not met (CER interval includes zero) |
| Amount figures | Not met (no exact gain) | Cannot be fully assessed (paired CER not calculated; exact gain observed) |
| Amount words | Not met (no exact gain) | Not met |
| Date | Cannot be fully assessed (paired CER not calculated; exact gain observed) | Not met (exact matches fall) |

**What this supports.** On the pre-registered rules, R-B payee provides a basis, within this exploratory data, for a follow-up evaluation of PP-OCRv6 Small as a recogniser on fresh held-out samples. The full-pipeline payee and amount-figure gains in F are observed but are confounded by the detector change (S3 uses a different detector than S0) and do not satisfy 9B as written.

**What this does not support.** Independent improvement, a 95% accuracy figure, production readiness, or integration into any production component. Section 9C of the protocol excludes all of these. Counts of 32 to 40 per field give wide intervals, and the labels were previously used for selection.
