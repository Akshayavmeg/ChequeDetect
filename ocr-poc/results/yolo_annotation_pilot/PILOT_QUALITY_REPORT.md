# Annotation pilot: quality and consistency report (schema v1.0)

Date 2026-11-30. This is an **annotation-workflow pilot**, not a training or accuracy experiment. The 20 images are **not independent evaluation data** (14 of the 20 are among the 40 labelled images already used for model selection; all 20 come from the 82 development images).

## 0. What was and was not done (read this first)
- **No image was viewed, decoded or uploaded by me.** Your YOLO brief says cheque images must never go to external OCR services and processing must stay local and offline; showing pixels to a hosted model would break that rule and might breach the IDRBT dataset's terms. Everything below comes from **local, non-visual evidence**: the frozen annotation file, three existing PaddleOCR outputs for the 82 development images, DATA.xlsx (bank), and file hashes.
- **No human annotator has annotated or reviewed anything yet.** The package is a *pre-annotation*: five classes carry the existing human boxes, three classes carry **unverified machine proposals** (text extent only), and every attribute that needs eyes is `PENDING_HUMAN`.
- Consequently, **inter-annotator agreement was not measured and no adjudication has happened** (0 of 269 items adjudicated). What follows is the evidence a human team should use, and the problems found in the schema.
- Sealed 30: untouched (non-development rows dropped on load). Signature: excluded entirely (its boxes were dropped on load and appear nowhere in the package or reports). No new images, no synthetic images, no customer data, nothing uploaded. No training, download, install, deployment or change to the application, Dual-OCR, M5-M9, database, containers or flags.

## 1. The pilot set
Exactly 20 of the 82 approved development images, chosen by a fixed rule before looking at any result (seed `YOLO-PILOT-1`, hash-ordered, bank quotas): **Axis 8, Canara 4, ICICI 4, Syndicate 4** (minority banks over-sampled; available 64 / 7 / 6 / 5). All 20 staged copies were hashed locally and match the frozen dataset manifest. Images stay in the read-only staging folder outside OneDrive and are not copied into the package.

## 2. Checks run and results
| Check | Method | Result |
|---|---|---|
| Package structure and schema rules | `yolo_pilot_validate.py` (self-test passes) | **0 structural problems**: 141 boxes in bounds, valid classes, signature absent, `PRESENT` states match boxes, no detector state used as ground truth |
| Attribute completeness | validator | 141 boxes x 5 attributes (`fill_state`, `truncation`, `legibility`, `label_in_box`, `lines`) are `PENDING_HUMAN`: **0 of 141 complete**. Precedence rules (crossed-out > overflow > partial > complete > empty) and the EMPTY/NONE/NOT_APPLICABLE consistency rule are implemented and self-tested but **cannot be applied to real values until humans fill them** |
| Box consistency across images | box size vs class mean | 1 outlier of 100 box-dimensions: IFSC width on `Cheque 309102` (z = 2.55) |
| Overlaps between field boxes (schema says none allowed) | geometry | **14 overlapping pairs in 11 of 20 images in the existing human boxes** (date|payee 8, IFSC|payee 6; 2.7% to 26.3% of the smaller box; largest `100832`, then `100828`, `100829`, `309094`, `120614`). Another 19 involve machine-proposed amount-words boxes (payee 16, amount-figures 3). **The "must not overlap" rule fails on existing data (schema issue S2)** |
| Possible clipped characters / tight edges | OCR text lines that straddle a box edge (10%-90% inside) in any of three OCR outputs | **205 straddle flags in 48 of 100 image-class pairs**: payee 19 of 20 images, account number 13, IFSC 8, amount-figures 6, date 2. For payee the bottom edge dominates (44 production-config flags, 31 bottom-only). The median share of a straddling line inside the box is only 0.13-0.34, so most flags look like **neighbouring printed lines touching the box edge**, not cut-off values. **Not provable without looking** |
| Text extent vs box | union of lines fully inside, margin as fraction of box size (production config) | Median margins are positive. Smallest (tightest) values: payee top -6.8% and bottom -4.8% of box height, IFSC top -5.3%, date bottom -1.4%, account-number left -0.1%: **text reaches or passes the edge in a few images** (list in `adjudication_log.csv`). Payee left margin median 0.4% of width: the payee box starts at the very start of the text row |
| Possibly empty fields | no OCR text inside the box in any of 3 sources | 4 flags, all **IFSC on the 4 ICICI images** (`100828`, `100829`, `100832`, `100835`). Possible causes: the IFSC is not where the box is, not printed in this form, or not read by OCR. Those same images have the largest IFSC|payee overlaps |
| Printed labels inside boxes | OCR lines inside each box matching label words | Payee box contains the "Pay" label line in **20/20** images and the "or Bearer/Order" label in **12/20**; the IFSC box contains an "IFSC" word in 12/20; the account-number box contains an account-word line in 10/20. The existing boxes therefore include labels. **This conflicts with the written label rule (S1)** |
| Absent fields | none confirmed | 0 `FIELD_ABSENT_CONFIRMED`. 19 `UNCERTAIN` (cheque number 16, amount words 3): no box and no OCR evidence, which is **not** evidence of absence |

## 3. Machine proposals for the three missing classes (UNVERIFIED; text extent only)
Method: lines from the existing OCR outputs matched by rule (bank keyword in the top 35% of the page; the 6-digit number from the filename found above the MICR band; number-word lines between the payee and account zones). They are **tight text boxes, not complete usable regions**: humans must verify and expand them to the printed frame or ruling.
| Class | Proposed | No proposal | Agreement among the 3 OCR sources (box IoU) |
|---|---|---|---|
| bank_name | 20/20 (3 sources: 16, 2: 1, 1: 3) | 0 | mean 0.88 over 33 pairs; 2 pairs below 0.5 (`100829` 0.42, `120614` 0.00) |
| cheque_number | **4/20** (all 3 sources) | **16/20** | mean 0.91 over 8 pairs. Evidence location: top printed number 4; **MICR band only 14**; not found 2 |
| amount_words | 17/20 (3 sources: 4, 2: 7, 1: 6) | 3 (`120614`, `120615`, `309101`) | mean 0.73 over 15 pairs; 2 pairs below 0.5 (`083656` 0.17, `100828` 0.11) |

## 4. Ambiguous or difficult cases to look at first
1. The four **ICICI** images `100828 / 100829 / 100832 / 100835`: IFSC box has no text, the largest IFSC|payee overlaps, fewer bank-name sources (a logo, not text). The ICICI layout may differ from the other three.
2. **Cheque number** on 16 of 20 images: no printed serial found above the MICR band (see S3).
3. **Payee bottom edge** (19 of 20 images) and its overlap with the amount-words row.
4. `Cheque 309102` IFSC width outlier; `120614` bank-name proposals disagree completely; `083656` and `100828` amount-words proposals disagree.
5. Machine amount-words boxes overlap the payee box in 16 of 17 images: the row boundary rule is missing (S6).

## 5. What a human team must still do (cannot be done without looking)
Verify every box edge for clipped characters; complete the five attributes for all 141 boxes; expand/verify the machine proposals; decide `UNCERTAIN` vs `PRESENT` vs `FIELD_ABSENT_CONFIRMED` for 19 items with recorded evidence; annotate the three distractor classes (none were annotated in this pilot); run the validator again; run the two-annotator process and record real disagreements. Steps and the log format are in `adjudication_log.csv` and `DISAGREEMENT_AND_ADJUDICATION_REPORT.md`.

## 6. Reproducibility
`ocr-poc/scripts/yolo_pilot_build.py` and `yolo_pilot_validate.py` regenerate every file here deterministically from frozen inputs (hashes checked on every run). No cheque text is written to any output.
