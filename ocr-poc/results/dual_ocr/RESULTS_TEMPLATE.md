# DUALOCR-1 results (TEMPLATE: to be filled once, after all runs; numbers only)
Exploratory comparison on development data whose labels were already used for model selection. No independent-improvement or 95% claim. Protocol and manifest hashes: `FREEZE.json`.

## 1. Run record
| Item | Value |
|---|---|
| Date, operator | |
| Harness hash (`HARNESS_FREEZE.json`) | |
| Protocol / manifest / template hashes verified | yes / no |
| Container image id, limits (`--memory 3g`) | |
| Out-of-memory kills | none / list |
| Sealed 30 accessed | no (hash and listing check) |
| Failures or timeouts (list, with codes) | |
| Determinism check against M3.8 outputs (S1, S2 on R-A and R-B) | identical / differences (counts) |

## 2. Eligible samples
| Field | Labelled | Excluded (`?` / `[none]` / `[?]`) | Scorable n |
|---|---|---|---|
| Payee | 40 | | expected 35 |
| Amount figures | 40 | | expected 38 |
| Amount words | 40 | | expected 32 |
| Date | 40 | | expected 40 |
| Cheque number | 82 | 0 | 82 |

## 3. Resources (per system and experiment)
| Experiment / system | Load (s) | Mean wall-clock per crop or image | Median | p95 | Max | Mean CPU time | Peak RSS (MB) | cgroup peak (MB) | Regions found | Empty outputs |
|---|---|---|---|---|---|---|---|---|---|---|
| R-A S0 / S1 / S2 | | | | | | | | | n/a | |
| R-B S0 / S1 / S2 | | | | | | | | | | |
| F S0 / S1 / S3 | | | | | | | | | | |

## 4. R-A: recogniser-only on annotated crops (separate table; payee exact is structurally 0)
| System | Date exact | Amount exact | Amount present | Payee present | Mean CER date / amount / payee |
|---|---|---|---|---|---|
| S0 production | | | | | |
| S1 English reference | | | | | |
| S2 v6 Small | | | | | |
Wilson 95% intervals for each exact count: (list).

## 5. R-B: recogniser-only on shared detections (separate table)
| System | Payee E2E / present | Figures E2E / present | Words E2E / present | Date E2E | Cheque number (82) | Mean CER payee / words | CER <= 0.2 payee / words |
|---|---|---|---|---|---|---|---|
| S0 | | | | | | | |
| S1 | | | | | | | |
| S2 | | | | | | | |

## 6. F: full pipelines (separate table; S3 confounds detector and recogniser)
| System | Payee E2E / present | Figures E2E / present | Words E2E / present | Date E2E | Cheque number (82) | Mean CER payee / words | Regions found |
|---|---|---|---|---|---|---|---|
| S0 | | | | | | | |
| S1 | | | | | | | |
| S3 | | | | | | | |
Pipeline-implementation effect: S0 (R-B) versus S0 (F): (differences per field).

## 7. Paired comparisons
Number of comparisons performed: __ ; pre-registered primary contrasts: 8; Bonferroni reference level 0.05/8 (context only, not applied).
| Contrast | Field | n | Only baseline right | Only candidate right | McNemar p | Paired CER diff [bootstrap 95%] |
|---|---|---|---|---|---|---|
| P1 S2 vs S0 (R-B) | Payee | | | | | |
| P2 S2 vs S0 (R-B) | Amount figures | | | | | |
| P3 S2 vs S0 (R-B) | Amount words | | | | | |
| P4 S2 vs S0 (R-B) | Date | | | | | |
| P5 S3 vs S0 (F) | Payee | | | | | |
| P6 S3 vs S0 (F) | Amount figures | | | | | |
| P7 S3 vs S0 (F) | Amount words | | | | | |
| P8 S3 vs S0 (F) | Date | | | | | |
| Regression: S2 vs S0 (R-B), S3 vs S0 (F) | Cheque number (82) | | | | | |
Secondary comparisons (listed separately, labelled secondary): S1 vs S0; S3 vs S2; R-A contrasts.

## 8. Acceptance review (protocol section 9)
| Criterion | Met? | Evidence |
|---|---|---|
| A. Run validity (all items) | | |
| B. Follow-up criteria per field (descriptive) | | |
| C. No accuracy, independence or production claim made | | |

## 9. Limitations restated
Labels already used for selection; n 32 to 40 per field; single reviewer; excluded `?` fields; detector and pipeline differences between R-B and F; S3 confounded; shared-workstation timing; no fresh held-out data; IDRBT commercial rights not cleared.

## 10. Conclusion (one paragraph, descriptive; no recommendation to integrate)
