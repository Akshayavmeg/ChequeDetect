# B1 development dataset audit

Metadata and existing annotation files only. No image opened, no sealed-set data read, no cheque text. Machine proposals are **not** ground truth.

- Development images: **82**; annotation rows matched: 82; without a row: 0; size mismatch CSV vs manifest: 0
- Image sizes: {'2372x1093': 3, '2365x1100': 32, '2387x1093': 5, '2365x1079': 38, '2365x1065': 4}; DPI [(300, 300)]; modes ['RGB']; duplicate hashes: 0
- Banks: {'SYNDICATE BANK': 5, 'ICICI BANK': 6, 'CANARA BANK': 7, 'AXIS BANK': 64}
- Leakage groups: 6 (sizes [52, 7, 6, 6, 6, 5])

| Class | Existing human boxes | Invalid | Area frac. median | Aspect median | Touching border | Status | Machine proposals (NOT truth) |
|---|---|---|---|---|---|---|---|
| bank_name | 0 | 0 | None | None | 0 | MACHINE_PROPOSAL_ONLY_NOT_GROUND_TRUTH | 20 |
| cheque_number | 0 | 0 | None | None | 0 | MACHINE_PROPOSAL_ONLY_NOT_GROUND_TRUTH | 4 |
| date | 82 | 0 | 0.0353 | 4.29 | 7 | EXISTING_HUMAN_BOXES_(original dataset annotation; not yet re-verified against schema v1.0) | 0 |
| payee | 82 | 0 | 0.104 | 19.34 | 10 | EXISTING_HUMAN_BOXES_(original dataset annotation; not yet re-verified against schema v1.0) | 0 |
| amount_figures | 82 | 0 | 0.0355 | 4.36 | 0 | EXISTING_HUMAN_BOXES_(original dataset annotation; not yet re-verified against schema v1.0) | 0 |
| amount_words | 0 | 0 | None | None | 0 | MACHINE_PROPOSAL_ONLY_NOT_GROUND_TRUTH | 17 |
| ifsc | 82 | 0 | 0.0057 | 5.89 | 0 | EXISTING_HUMAN_BOXES_(original dataset annotation; not yet re-verified against schema v1.0) | 0 |
| account_number | 82 | 0 | 0.0297 | 6.63 | 0 | EXISTING_HUMAN_BOXES_(original dataset annotation; not yet re-verified against schema v1.0) | 0 |

Trainable today (>=1 human box): ['date', 'payee', 'amount_figures', 'ifsc', 'account_number']
Not trainable until human annotation: ['bank_name', 'cheque_number', 'amount_words']

## Overlapping human boxes (fraction of the smaller box)
- date|payee: 30 images, max 0.195
- ifsc|payee: 8 images, max 0.263

## Not represented
['FIELD_ABSENT_CONFIRMED', 'UNCERTAIN', 'photo/damaged/rotated/low-quality']

## Risks
- 82 images / one dominant layout: any metric measures memorisation of this template, not generalisation.
- No absent-field, rotated, photographed, damaged or low-quality examples: the detector cannot learn or be tested on them.
- 6 leakage groups: a random image-level split leaks near-identical neighbours; use a grouped split.
- Axis Bank dominates (64 of 82): per-bank results for the others rest on 5-7 images.
- Only 5 classes have human boxes; bank_name, cheque_number, amount_words have none (41 machine proposals in the pilot are NOT ground truth).
- 40 of the dev images were used for earlier model selection; the sealed 30 are consumed and must never be used here.
