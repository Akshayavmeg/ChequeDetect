# M3.7 text recognition evaluation: IDRBT, 112 original images

> Reading guide. **Verified ground truth** = cheque number and bank name only. **PROXY** = IFSC format / bank-code consistency, NOT accuracy. **DIAGNOSTIC** = payee/amount term presence from probable xlsx metadata, NOT accuracy. Date and account number have no labels. Raw OCR text is stored outside OneDrive and is not in this report. No 95% claim is made or implied.

## hybrid

### A. End-to-end page extraction vs VERIFIED ground truth

- Cheque number exact match: 8/112 = 7.1% (95% CI 4-14%); predicted at all: 112/112 = 100.0% (95% CI 97-100%); precision when predicted: 8/112 = 7.1% (95% CI 4-14%)
- Correct number among candidate 6-digit runs: 91/112 = 81.2% (95% CI 73-87%); lenient digit-substring presence (diagnostic): 106/112 = 94.6% (95% CI 89-98%)
- Confidence of chosen candidate: mean 0.951 when correct vs 0.996 when wrong; correct among conf>=0.95: 5/108
- Proposed split (descriptive): dev 6/82 = 7.3% (95% CI 3-15%); test 2/30 = 6.7% (95% CI 2-21%)

Bank name classification (majority-class baseline = 77.7%, so accuracy must be read against it):

| Variant | Accuracy | Macro recall | UNKNOWN rate |
|---|---|---|---|
| K | 104/112 = 92.9% (95% CI 86-96%) | 0.75 | 8/112 = 7.1% (95% CI 4-14%) |
| I | 17/112 = 15.2% (95% CI 10-23%) | 0.5 | 95/112 = 84.8% (95% CI 77-90%) |
| K+I | 104/112 = 92.9% (95% CI 86-96%) | 0.75 | 8/112 = 7.1% (95% CI 4-14%) |

IFSC (PROXY, not accuracy): strict format found 112/112 = 100.0% (95% CI 97-100%); relaxed (5th char O->0) 112/112 = 100.0% (95% CI 97-100%); bank code consistent with verified bank 17/112 = 15.2% (95% CI 10-23%)

### B. Region-conditioned recognition (GT IFSC box, PROXY)

- format found 112/112 = 100.0% (95% CI 97-100%); bank code consistent 17/112 = 15.2% (95% CI 10-23%)

### C. DIAGNOSTIC only: term presence of probable xlsx metadata (NOT accuracy)

| Part vs region | Presence>=0.8 | Control presence | Mean sim | Control sim | n |
|---|---|---|---|---|---|
| LETTERS_WRITTEN_1.part1_alpha_vs_name_region | 0.589 | 0.062 | 0.797 | 0.521 | 112 |
| LETTERS_WRITTEN_1.part2_words_vs_upper_region | 0.467 | 0.289 | 0.761 | 0.678 | 90 |
| LETTERS_WRITTEN_1.part3_digits_vs_amount_region | 0.812 | 0.304 | 0.859 | 0.621 | 112 |
| LETTERS_WRITTEN_2.part1_alpha_vs_name_region | 0.82 | 0.236 | 0.901 | 0.611 | 89 |
| LETTERS_WRITTEN_2.part2_words_vs_upper_region | 0.75 | 0.55 | 0.874 | 0.783 | 20 |

Name region non-empty: 112/112 = 100.0% (95% CI 97-100%); amount region has >=3 digits: 106/112 = 94.6% (95% CI 89-98%)

### D. Line confidence (NOT accuracy)

- all lines: n=4006, mean 0.809, median 0.927
- by GT region: date: mean 0.844 (n=518, share<0.8 0.286); amount: mean 0.746 (n=161, share<0.8 0.497); ifsc: mean 0.97 (n=112, share<0.8 0.0); acno: mean 0.924 (n=263, share<0.8 0.095); name: mean 0.801 (n=531, share<0.8 0.38)

### E. Latency and failures

- latency per image (s): {'mean': 7.2, 'median': 6.76, 'p95': 10.57, 'max': 11.79}; peak RSS 1636 MB; CPU cores 1.92; wall 807.1 s
- processing failures: 0 ; images with zero recognised lines: 0; determinism: {'images': 10, 'identical_text_on_rerun': 10}; dataset hashes unchanged after run: True

## standard

### A. End-to-end page extraction vs VERIFIED ground truth

- Cheque number exact match: 7/112 = 6.2% (95% CI 3-12%); predicted at all: 112/112 = 100.0% (95% CI 97-100%); precision when predicted: 7/112 = 6.2% (95% CI 3-12%)
- Correct number among candidate 6-digit runs: 85/112 = 75.9% (95% CI 67-83%); lenient digit-substring presence (diagnostic): 106/112 = 94.6% (95% CI 89-98%)
- Confidence of chosen candidate: mean 0.945 when correct vs 0.995 when wrong; correct among conf>=0.95: 3/107
- Proposed split (descriptive): dev 5/82 = 6.1% (95% CI 3-14%); test 2/30 = 6.7% (95% CI 2-21%)

Bank name classification (majority-class baseline = 77.7%, so accuracy must be read against it):

| Variant | Accuracy | Macro recall | UNKNOWN rate |
|---|---|---|---|
| K | 104/112 = 92.9% (95% CI 86-96%) | 0.75 | 8/112 = 7.1% (95% CI 4-14%) |
| I | 16/112 = 14.3% (95% CI 9-22%) | 0.475 | 96/112 = 85.7% (95% CI 78-91%) |
| K+I | 104/112 = 92.9% (95% CI 86-96%) | 0.75 | 8/112 = 7.1% (95% CI 4-14%) |

IFSC (PROXY, not accuracy): strict format found 112/112 = 100.0% (95% CI 97-100%); relaxed (5th char O->0) 112/112 = 100.0% (95% CI 97-100%); bank code consistent with verified bank 16/112 = 14.3% (95% CI 9-22%)

### B. Region-conditioned recognition (GT IFSC box, PROXY)

- format found 112/112 = 100.0% (95% CI 97-100%); bank code consistent 17/112 = 15.2% (95% CI 10-23%)

### C. DIAGNOSTIC only: term presence of probable xlsx metadata (NOT accuracy)

| Part vs region | Presence>=0.8 | Control presence | Mean sim | Control sim | n |
|---|---|---|---|---|---|
| LETTERS_WRITTEN_1.part1_alpha_vs_name_region | 0.598 | 0.089 | 0.796 | 0.536 | 112 |
| LETTERS_WRITTEN_1.part2_words_vs_upper_region | 0.522 | 0.311 | 0.777 | 0.698 | 90 |
| LETTERS_WRITTEN_1.part3_digits_vs_amount_region | 0.804 | 0.304 | 0.858 | 0.623 | 112 |
| LETTERS_WRITTEN_2.part1_alpha_vs_name_region | 0.787 | 0.213 | 0.889 | 0.599 | 89 |
| LETTERS_WRITTEN_2.part2_words_vs_upper_region | 0.65 | 0.45 | 0.856 | 0.768 | 20 |

Name region non-empty: 112/112 = 100.0% (95% CI 97-100%); amount region has >=3 digits: 106/112 = 94.6% (95% CI 89-98%)

### D. Line confidence (NOT accuracy)

- all lines: n=4006, mean 0.81, median 0.928
- by GT region: date: mean 0.843 (n=518, share<0.8 0.29); amount: mean 0.746 (n=161, share<0.8 0.497); ifsc: mean 0.971 (n=112, share<0.8 0.0); acno: mean 0.925 (n=263, share<0.8 0.091); name: mean 0.802 (n=531, share<0.8 0.392)

### E. Latency and failures

- latency per image (s): {'mean': 13.38, 'median': 11.7, 'p95': 25.36, 'max': 31.75}; peak RSS 1562 MB; CPU cores 1.9; wall 1498.5 s
- processing failures: 0 ; images with zero recognised lines: 0; determinism: {'images': 10, 'identical_text_on_rerun': 10}; dataset hashes unchanged after run: True

## Hybrid vs standard (same images)

| Outcome | both | only hybrid | only standard | neither | McNemar exact p |
|---|---|---|---|---|---|
| cheque_number_correct | 7 | 1 | 0 | 104 | 1.0 |
| bank_correct_K+I | 104 | 0 | 0 | 8 | 1.0 |
| ifsc_bank_code_consistent | 16 | 1 | 0 | 95 | 1.0 |

Line agreement (standard is NOT ground truth): identical line count on 112/112 images; 4006 matched lines; identical text 90.14%; mean CER between them 0.0118; mean |confidence diff| 0.0046; unmatched lines hybrid 0 / standard 0