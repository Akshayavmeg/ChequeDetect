# eval30-1 results (one-time, descriptive; numbers only, n=30, no tuning, no production change)
Scorable n: cheque no. 30, amount figures 30, amount words 30, date 28, payee 29 (3 fields unscorable: `?` in label).
E2E = production extractor output exactly equals label. PRES = label text present somewhere in OCR output (full page; same as body band except cheque number).

| field (n) | prod E2E | en_mobile E2E | server E2E | prod PRES | en_mobile PRES | server PRES | trocr PRES (body band) |
|---|---|---|---|---|---|---|---|
| cheque number (30) | 29 | 28 | 27 | 29 | 30 | 30 | 0 (outside band) |
| amount figures (30) | 3 | 3 | 1 | 19 | 24 | 21 | 11 |
| amount words (30) | 0 | 0 | 1 | 0 | 4 | 1 | 1 |
| date (28) | 13 | 14 | 12 | 13 | 14 | 12 | 0 |
| payee (29) | 0 | 2 | 3 | 0 | 4 | 4 | 1 |

Mean edit distance (CER, full page): words prod .322 / en .226 / server .284 / trocr .334; payee .231 / .179 / .174 / .387.
Paired vs prod: only trocr date presence is significant (13 vs 0, exact McNemar p=0.0002, TrOCR worse); all others p>=0.0768.
Runtime: prod 16.2 s/img (peak 1565 MB), en_mobile 14.0 s (1392), server 31.0 s (1646), trocr 5.5 s/crop, 805 crops, peak 2850 MB of 3 GB, load 112 s. No failures in any system.
Caveats: images passed to engine by path (TIFF); en_PP-OCRv5_server_rec substitution; TrOCR measured on detector line boxes in body band only; descriptive, not a go/no-go.
