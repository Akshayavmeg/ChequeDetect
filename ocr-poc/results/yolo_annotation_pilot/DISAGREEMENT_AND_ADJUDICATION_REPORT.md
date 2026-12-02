# Disagreement and adjudication report (20-image pilot)

## 1. Status
| Item | Result |
|---|---|
| Human annotators who worked on the pilot | **0** |
| Inter-annotator agreement | **Not measured** (needs two independent human annotators) |
| Items adjudicated | **0 of 269** |
| `FIELD_ABSENT_CONFIRMED` decisions | **0** (each needs two annotators, an adjudicator and recorded evidence) |
| Items kept `UNCERTAIN` | 19 (cheque number 16, amount words 3) |
I did not view any image, so I did not make or simulate annotator decisions. What this report holds is the **disagreement between independent evidence sources** and the queue a human team must resolve.

## 2. Disagreement between evidence sources
| Comparison | Cases | Meaning |
|---|---|---|
| Existing human box vs OCR line straddling a box edge (3 OCR outputs) | 205 flags in 48 of 100 image-class pairs (payee 19 of 20 images, account number 13, IFSC 8, amount-figures 6, date 2) | A neighbouring or cut line near the edge; a human must see whether a value character is clipped |
| Existing human box vs OCR: no text inside | 4 (IFSC on the 4 ICICI images) | Field misplaced, not printed, or unread |
| Field boxes overlapping (schema forbids it) | 14 existing pairs in 11 images; 19 more involving machine proposals | Schema rule vs real layout (S2) |
| Machine proposals: OCR source vs OCR source (IoU below 0.5) | bank_name 2 (`100829`, `120614`), amount_words 2 (`083656`, `100828`) | The three OCR outputs located different lines |
| Proposal coverage | cheque_number: none for 16 images; amount_words: none for 3 | Needs a human decision (`UNCERTAIN` stays until seen) |

## 3. Adjudication queue
`adjudication_log.csv` (269 rows, every status `PENDING_HUMAN`): for each flagged item it holds the image, class, evidence (source, edge, fraction inside, line index; **no text values**), and blank columns for `annotator_1_decision`, `annotator_2_decision` and `adjudicated_outcome_and_evidence`.
Row mix: straddle flags 205, possibly empty 4, `UNCERTAIN` slots 19, machine proposals to verify and expand 41 (some images carry several), total 269. Suggested order: (1) the four ICICI images, (2) the 33 overlap cases, (3) the cheque-number and amount-words `UNCERTAIN` slots, (4) payee-edge flags, (5) machine proposals.

## 4. Procedure the human team should follow
1. Open each image locally from the staging path (read-only) in an offline, self-hosted tool. Do not upload anywhere.
2. Annotator 1 and annotator 2 decide each queue row independently without seeing each other's answer; fill the two decision columns using schema v1.0 values.
3. An adjudicator resolves differences and writes the outcome and the **evidence**.
4. For a field believed absent: both annotators and the adjudicator must agree, the layout family must be recorded, and the evidence must name why (for example "no printed region for this field on this layout family"). Otherwise keep `UNCERTAIN`. A missed OCR reading or an empty-looking zone is never enough.
5. Re-run `yolo_pilot_validate.py`; compute agreement (box IoU and attribute agreement per class) from the two annotators' columns.
6. Annotators must not copy cheque text into notes.

## 5. Not done, by design
No decision on any item was made by me. No operator absence confirmation exists (`FIELD_ABSENT_CONFIRMED` is operator-only in the application, approved as B16). The detector is not implemented and never declares a field absent.
