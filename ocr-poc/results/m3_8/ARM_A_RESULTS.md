# M3.8-1 Arm A results (recogniser only, fixed annotated crops, dev only; numbers only)
Crops: 246 (82 x date/amount/name), manifest SHA-256 starts 060e430e. Labelled images 40; fields with ? excluded: date n=40, amount n=38, name n=35. No failures in any run.
| Recogniser | date exact | amount exact | amount present | name exact | name present | mean CER date / amount / name |
|---|---|---|---|---|---|---|
| en_mobile (baseline) | 3/40 | 12/38 | 17/38 | 0/35 | 4/35 | 0.447 / 0.184 / 0.194 |
| v6_small | 1/40 | 7/38 | 19/38 | 0/35 | 1/35 | 0.656 / 0.208 / 0.227 |
| v6_medium | 6/40 | 12/38 | 22/38 | 0/35 | 7/35 | 0.594 / 0.174 / 0.136 |
Paired vs en_mobile (exact McNemar): all p >= 0.2266. Paired CER differences (candidate - baseline, bootstrap 95%): small date +0.209 [0.113, 0.300]; medium date +0.147 [0.050, 0.247] (both worse than baseline on date CER); other fields' intervals include 0 (medium name -0.058 [-0.131, 0.004]).
Runtime per crop mean / p95 s, load s, peak RSS MB: en_mobile 0.60 / 1.93, 5.4, 470; v6_small 0.48 / 1.46, 33.9 (first load), 536; v6_medium 0.37 / 0.64, 5.5, 598.
Agreement with en_mobile on all 246 crops (identical normalised reads / mean CER between): small 5 / 0.658, medium 5 / 0.836.
Limitations: the date boxes are comb boxes, reads average 3.7-6.6 characters vs 8 digits (empty reads: en 6, small 18, medium 6 of 82); the payee crop also contains printed text, so payee exact match is 0/35 for all and only CER/presence are informative; n is 35-40.
