# DUALOCR-2 results (numbers only)
Exploratory comparison on development data whose labels were already used for model selection. No independent-improvement or 95% claim.

## 3. Resources
| Run | Load (s) | Mean wall (s) | p95 wall | Max wall | Mean CPU (s) | Peak RSS (MB) | cgroup peak (MB) | Failures |
|---|---|---|---|---|---|---|---|---|
| F_S0 | 6.64 | 16.0561 | 29.9348 | 37.8362 | 29.8299 | 1573 | 1364 | 0 |
| F_S1 | 6.92 | 12.7707 | 21.0583 | 25.1442 | 24.5964 | 1375 | 1161 | 0 |
| F_S3 | 13.33 | 13.8013 | 25.475 | 31.7571 | 25.9204 | 1624 | 1409 | 0 |
| RA_S0 | 9.62 | 0.2341 | 0.4772 | 0.6832 | 0.4108 | 534 | 1064 | 0 |
| RA_S1 | 4.26 | 0.2095 | 0.4197 | 0.6239 | 0.3601 | 481 | 267 | 0 |
| RA_S2 | 6.94 | 0.2008 | 0.3778 | 1.4656 | 0.3082 | 533 | 318 | 0 |
| RB_S0 | 4.79 | 5.2237 | 10.4559 | 12.8138 | 10.5708 | 642 | 427 | 0 |
| RB_S1 | 4.23 | 5.522 | 11.9795 | 12.9872 | 11.2168 | 544 | 329 | 0 |
| RB_S2 | 12.64 | 4.2951 | 11.4115 | 14.8079 | 8.5981 | 680 | 464 | 0 |

## 4. R-A (payee exact match is not reported)
| System | Date exact | Amount exact | Amount present | Payee present | Payee CER | Mean CER date / amount | Payee reads beginning with the printed label |
|---|---|---|---|---|---|---|---|
| S0 | 1/40 | 7/38 | 10/38 | 0/35 | 0.426 | 0.503 / 0.306 | 35/82 |
| S1 | 3/40 | 12/38 | 17/38 | 4/35 | 0.194 | 0.447 / 0.184 | 53/82 |
| S2 | 1/40 | 7/38 | 19/38 | 1/35 | 0.227 | 0.656 / 0.208 | 71/82 |

## 5. R-B
| System | Payee E2E / present | Figures E2E / present | Words E2E / present | Date E2E | Cheque number | Regions | Merged pay lines (images) |
|---|---|---|---|---|---|---|---|
| S0 | 2/35 / 5/35 | 4/38 / 18/38 | 0/32 / 0/32 | 17/40 | 76/82 | 2937 | 2 |
| S1 | 4/35 / 12/35 | 4/38 / 29/38 | 1/32 / 5/32 | 20/40 | 79/82 | 2937 | 1 |
| S2 | 5/35 / 12/35 | 4/38 / 29/38 | 0/32 / 6/32 | 20/40 | 82/82 | 2937 | 0 |

## 6. F
| System | Payee E2E / present | Figures E2E / present | Words E2E / present | Date E2E | Cheque number | Regions | Merged pay lines (images) |
|---|---|---|---|---|---|---|---|
| S0 | 2/35 / 2/35 | 4/38 / 18/38 | 0/32 / 0/32 | 17/40 | 76/82 | 2937 | 2 |
| S1 | 4/35 / 9/35 | 4/38 / 29/38 | 1/32 / 5/32 | 21/40 | 77/82 | 2937 | 1 |
| S3 | 11/35 / 13/35 | 9/38 / 28/38 | 0/32 / 2/32 | 13/40 | 82/82 | 2878 | 0 |

## 7. Paired comparisons (only baseline right / only candidate right; McNemar p)
| Contrast | Field | n | Only baseline | Only candidate | p |
|---|---|---|---|---|---|
| P1-P4 S2 vs S0 (R-B) | name | 35 | 0 | 3 | 0.25 |
| P1-P4 S2 vs S0 (R-B) | amount | 38 | 2 | 2 | 1.0 |
| P1-P4 S2 vs S0 (R-B) | words | 32 | 0 | 0 | 1.0 |
| P1-P4 S2 vs S0 (R-B) | date | 40 | 2 | 5 | 0.4531 |
| P1-P4 S2 vs S0 (R-B) | chequeNumber | 82 | 0 | 6 | 0.0312 |
| P5-P8 S3 vs S0 (F) | name | 35 | 0 | 9 | 0.0039 |
| P5-P8 S3 vs S0 (F) | amount | 38 | 1 | 6 | 0.125 |
| P5-P8 S3 vs S0 (F) | words | 32 | 0 | 0 | 1.0 |
| P5-P8 S3 vs S0 (F) | date | 40 | 8 | 4 | 0.3877 |
| P5-P8 S3 vs S0 (F) | chequeNumber | 82 | 0 | 6 | 0.0312 |
| S1 vs S0 (R-B) [secondary] | name | 35 | 0 | 2 | 0.5 |
| S1 vs S0 (R-B) [secondary] | amount | 38 | 3 | 3 | 1.0 |
| S1 vs S0 (R-B) [secondary] | words | 32 | 0 | 1 | 1.0 |
| S1 vs S0 (R-B) [secondary] | date | 40 | 1 | 4 | 0.375 |
| S1 vs S0 (R-B) [secondary] | chequeNumber | 82 | 3 | 6 | 0.5078 |
| S1 vs S0 (F) [secondary] | name | 35 | 0 | 2 | 0.5 |
| S1 vs S0 (F) [secondary] | amount | 38 | 3 | 3 | 1.0 |
| S1 vs S0 (F) [secondary] | words | 32 | 0 | 1 | 1.0 |
| S1 vs S0 (F) [secondary] | date | 40 | 0 | 4 | 0.125 |
| S1 vs S0 (F) [secondary] | chequeNumber | 82 | 5 | 6 | 1.0 |
| S3 vs S2 [secondary] | name | 35 | 0 | 6 | 0.0312 |
| S3 vs S2 [secondary] | amount | 38 | 0 | 5 | 0.0625 |
| S3 vs S2 [secondary] | words | 32 | 0 | 0 | 1.0 |
| S3 vs S2 [secondary] | date | 40 | 8 | 1 | 0.0391 |
| S3 vs S2 [secondary] | chequeNumber | 82 | 0 | 0 | 1.0 |

## 8. Determinism check against the preserved M3.8 outputs
{"RA_S1": {"items": 246, "compared": 246, "identical": 246}, "RA_S2": {"items": 246, "compared": 246, "identical": 246}, "RB_S1": {"items": 82, "compared": 82, "identical": 82}, "RB_S2": {"items": 82, "compared": 82, "identical": 82}}

Counts only. No cheque text or label value appears in this file.
