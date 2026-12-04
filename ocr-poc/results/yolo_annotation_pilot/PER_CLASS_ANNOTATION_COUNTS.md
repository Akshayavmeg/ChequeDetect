# Per-class annotation counts (20-image pilot, schema v1.0)

Provenance matters: **only the "existing human box" counts are human annotations**. "Machine proposal" boxes are unverified text-extent suggestions. **Nothing has been verified by a second annotator.**

| Class | Images with a box | Existing human box | Machine proposal (unverified) | `UNCERTAIN` (no box, no evidence) | `FIELD_ABSENT_CONFIRMED` | Attributes complete |
|---|---|---|---|---|---|---|
| bank_name | 20 | 0 | 20 | 0 | 0 | 0 |
| cheque_number | 4 | 0 | 4 | **16** | 0 | 0 |
| date | 20 | 20 | 0 | 0 | 0 | 0 |
| payee | 20 | 20 | 0 | 0 | 0 | 0 |
| amount_figures | 20 | 20 | 0 | 0 | 0 | 0 |
| amount_words | 17 | 0 | 17 | **3** | 0 | 0 |
| ifsc | 20 | 20 | 0 | 0 | 0 | 0 |
| account_number | 20 | 20 | 0 | 0 | 0 | 0 |
| **Total field boxes** | **141** | **100** | **41** | **19** | **0** | **0** |
Distractor classes (`printed_label`, `micr_band`, `stamp_or_watermark`): **0 boxes**: they need visual annotation and were not attempted. Signature: not annotated, not exported, not counted.

**Ground-truth field states over 160 image-class slots (20 images x 8 classes):** `PRESENT` 141, `UNCERTAIN` 19, `FIELD_ABSENT_CONFIRMED` 0. `NOT_DETECTED_NEEDS_REVIEW` is a detector output state and is not used as ground truth.

**Pilot images by bank:** Axis 8, Canara 4, ICICI 4, Syndicate 4. In the 40 labelled development set: 14 of 20.

**Missing or uncertain cases in plain terms**
- Cheque number: 16 of 20 images have no printed serial above the MICR band in the OCR evidence; 14 of them show it only in the MICR band and 2 show it nowhere.
- Amount in words: 3 images (`120614`, `120615`, `309101`) have no proposal.
- IFSC: all 20 have a human box, but 4 (all ICICI) contain no OCR text and need a look.
- These counts describe a 20-image pilot of one standard layout family set. They say nothing about how often fields are absent on real cheques.
