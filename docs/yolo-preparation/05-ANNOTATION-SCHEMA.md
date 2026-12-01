# Field-region annotation schema, version 1.0 (DRAFT FOR REVIEW)

Status: draft for approval. The convention (complete usable field regions with attributes) is approved; this document fixes the exact definitions and values. Nothing has been annotated, collected, trained or deployed. **Signature is entirely out of scope**: it is not a class, not a distractor, and is not annotated, detected or used (see 5.4).

## 1. Bounding-box convention (approved)
**One axis-aligned box per field instance around the complete usable field region.**
- **Complete:** the box encloses the entire area that holds or is reserved for the value: the printed frame, ruling, grid or printed value text, **and** every pen stroke or printed character of the value, including any that overflow the printed zone. A character of the value is never clipped.
- **Usable:** the box is a region a downstream step can use to read the field. It must not include another field's region.
- **Both kinds of fields:** printed fields (bank name, cheque number, IFSC, account number) and handwritten fields (date, payee, amount in figures, amount in words) use the same rule. Typed or stamped values in a normally handwritten field are annotated the same way.
- **Tolerance:** box edges lie within about 1-3% of the field's height outside the outermost ink, print or frame, never inside it. Boxes of different **field** classes must not overlap; where frames touch, split on the shared border. A distractor box may lie inside or overlap a field box (for example a printed label inside the payee zone).
- **Printed label words** ("Pay", "Rupees", "or Bearer", "A/c No."): included in the box only when they lie inside the field's own printed frame or ruled zone; otherwise excluded. Either way the attribute `label_in_box` records it, so crops can be adjusted later without re-annotation.
- **Multi-line values:** one box around all lines if they are contiguous; otherwise one box per line sharing an `instance_id`.
- The existing 82-image annotation file already follows this convention for five classes (box geometry measured; visual consistency to be confirmed in the pilot).

## 2. Classes (eight field classes and three distractor classes)
| Id | Class | Region | Writing normally |
|---|---|---|---|
| 0 | `bank_name` | Printed bank name and/or logo area that identifies the issuing bank | PRINTED |
| 1 | `cheque_number` | The printed cheque serial number area (the MICR copy of the number belongs to `micr_band`) | PRINTED |
| 2 | `date` | Whole date zone including the printed DD/MM/YYYY grid or line | HANDWRITTEN |
| 3 | `payee` | Whole payee zone: the ruled line/area where the payee is written, up to the "or Bearer" label, including overflow | HANDWRITTEN |
| 4 | `amount_figures` | Whole numeric amount zone including the rupee frame | HANDWRITTEN |
| 5 | `amount_words` | Whole "Rupees ..." words zone (one box if the lines are contiguous) | HANDWRITTEN |
| 6 | `ifsc` | Printed IFSC text area | PRINTED |
| 7 | `account_number` | Printed account-number text area | PRINTED |
| 8 | `printed_label` (distractor) | Fixed printed label words: "Pay", "Rupees", "or Bearer", "A/c No.", "Date" | PRINTED |
| 9 | `micr_band` (distractor) | The MICR band at the foot of the cheque | PRINTED |
| 10 | `stamp_or_watermark` (distractor) | Bank stamps, rubber stamps, watermarks and security patterns that carry text | PRINTED / MIXED |
**Distractors are 3, not 4.** They are annotated so the detector learns not to fire on them; they are not used downstream. There is no signature class.

## 3. Attribute values (exact)
All attributes except `instance_id` are required on every field and distractor box unless marked optional.
### 3.1 `writing_type` (what produced the value inside the box)
| Value | Definition | Example |
|---|---|---|
| `PRINTED` | Machine-produced text (printed, typed, laser, stamped by machine) | Printed IFSC; a typed payee |
| `HANDWRITTEN` | Written by hand with pen or pencil | A hand-written date |
| `MIXED` | Both kinds of value inside the same box | A printed amount with a handwritten correction |
| `NONE` | No value is present (only valid with `fill_state=EMPTY`) | An empty payee zone |
Printed furniture (frame, ruling, labels) does **not** count as a value.

### 3.2 `fill_state` (how much of the field is filled). Mutually exclusive; apply in this precedence order
1. `CROSSED_OUT`: the value is struck through, overwritten by cancelling marks, or visibly cancelled. (Applies even if the cancelled value is also overflowing or partial.)
2. `OVERFLOW`: any part of the value (ink or print) extends outside the printed zone or frame; the box is enlarged to contain it.
3. `PARTIAL`: some value is present but visibly incomplete for that field (examples: a date with only day and month; an amount in words that stops mid-phrase; a payee with only an initial). Judged from what is visible, **not** from whether the content is correct.
4. `COMPLETE`: a value that appears complete and lies within the zone.
5. `EMPTY`: the zone exists and contains no value (`writing_type=NONE`).

### 3.3 `truncation` (is the field cut off by the capture?)
| Value | Definition |
|---|---|
| `NONE` | The whole field region is visible |
| `IMAGE_EDGE` | Part of the field is outside the image (cropped page, partial photo). The box is clipped at the image border |
| `OCCLUSION` | Part of the field is hidden by a fold, finger, object, stamp, tape or tear |

### 3.4 `legibility` (can a person read the value?)
| Value | Definition |
|---|---|
| `CLEAR` | A reviewer can read the entire value |
| `PARTIALLY_ILLEGIBLE` | Some characters or words cannot be read although others can |
| `ILLEGIBLE` | Ink or print is present but none of the value can be read |
| `NOT_APPLICABLE` | `fill_state=EMPTY` |
Illegibility describes the image, not the writer's correctness. Do not guess unreadable characters.

### 3.5 Other box attributes
`label_in_box`: `YES` | `NO`. `lines`: integer 1-3. `instance_id`: optional string (only for several boxes of one field). `annotator_note`: optional free text; **must not contain personal data or a transcription of the value**.

### 3.6 Image-level attributes
`capture`: `FLATBED_SCAN` | `MFD_SCAN` | `CTS_SCANNER` | `PHONE_PHOTO` | `OTHER`. `orientation_deg`: 0 | 90 | 180 | 270. `skew_deg`: number (estimate, optional). `image_quality`: `GOOD` | `DEGRADED` | `SEVERE`. `bank`: controlled list. `layout_family`: controlled list (for example CTS-2010 standard, legacy, corporate, other). `language`: set of `EN` | `HI` | other codes. `material_source`: `SPECIMEN_AUTHORISED` | `TEST_ACCOUNT_AUTHORISED`. `page_quad`: optional four corner points (photographs only).

## 4. Field presence states: absent vs not found (kept strictly separate)
### 4.1 Ground truth (annotation) states, one per class per image
| State | Meaning | Rule |
|---|---|---|
| `PRESENT` | The field exists on this cheque | A box exists (even for `fill_state=EMPTY`) |
| `FIELD_ABSENT_CONFIRMED` | This cheque layout has no such field | No box. Both annotators agree the layout has no such field **and** the adjudicator confirms, with the `layout_family` recorded |
| `UNCERTAIN` | Annotators cannot tell (damage, crop, unusual layout) | No box. **Excluded** from absent-field and missed-field metrics |
A field that is present but not annotated is an annotation error, never `FIELD_ABSENT_CONFIRMED`.

### 4.2 Detector output states, one per class per cheque
| State | Meaning | Who may set it |
|---|---|---|
| `DETECTED` | A box with a detection score at or above the class threshold | The detector |
| **`NOT_DETECTED_NEEDS_REVIEW`** | **No box at or above threshold. This is a missed detection or an absent field: the system cannot tell.** It is the default whenever nothing is detected | The detector pipeline |
| **`FIELD_ABSENT_CONFIRMED`** | A person or a reviewed record has established that the field does not exist on this cheque | **Only** (a) an operator confirmation in the review screen, or (b) a reviewed, approved layout record naming the layout family as having no such field. **Never the model's silence alone** |
Consequences: the detector never reports "absent" by itself; a missed detection can never silently remove a field from validation; `NOT_DETECTED_NEEDS_REVIEW` routes the field to the existing manual-review path. Metrics keep the cases apart: missed-field rate = ground-truth `PRESENT` fields reported as `NOT_DETECTED_NEEDS_REVIEW`; false detection on absent = detections where the ground truth is `FIELD_ABSENT_CONFIRMED`.

## 5. Worked examples (described in words; no real or generated cheque image is used)
**5.1 Complete printed field.** An IFSC printed in a small box. Box: the printed IFSC text with a 1-3% margin. `writing_type=PRINTED`, `fill_state=COMPLETE`, `truncation=NONE`, `legibility=CLEAR`, `label_in_box=NO`, `lines=1`.
**5.2 Handwritten payee with an overflowing tail.** The name starts after the "Pay" label, runs along the ruled line, and its last letters pass the right end of the line. Box: from the start of the ruled zone to the end of the overflowing letters. `HANDWRITTEN`, `OVERFLOW`, `NONE`, `CLEAR`, `label_in_box=NO` (the "Pay" label lies outside the zone). The "Pay" word is a separate `printed_label` box.
**5.3 Date with the grid and partial entry.** A date grid with only "12 11" written. Box: the whole grid plus the writing. `HANDWRITTEN`, `PARTIAL`, `NONE`, `CLEAR`.
**5.4 Empty amount-in-words zone.** The "Rupees" line has no writing. Box: the ruled zone. `writing_type=NONE`, `fill_state=EMPTY`, `legibility=NOT_APPLICABLE`. Ground-truth state `PRESENT`.
**5.5 Amount in figures crossed out.** A figure written and struck through, rewritten beside it. Box: the whole frame including the cancelled figure and the new one. `HANDWRITTEN`, `CROSSED_OUT` (precedence rule 1), `PARTIALLY_ILLEGIBLE` if the struck figure cannot be read.
**5.6 Photograph with the right edge cut off.** The date field is half outside the photo. Box clipped at the image border. `truncation=IMAGE_EDGE`; `fill_state` and `legibility` judged on what is visible.
**5.7 Field not on this layout.** A cheque layout with no printed bank-name area outside the logo. If both annotators and the adjudicator confirm: no box; image-level state `FIELD_ABSENT_CONFIRMED` for `bank_name` with `layout_family` recorded. If it is merely damaged or cropped: `UNCERTAIN`.
**5.8 Two-line amount in words.** Two contiguous lines: one box around both, `lines=2`. If a printed rule or stamp separates them so they are not contiguous: two boxes with the same `instance_id`.
**5.9 Stamp over the payee.** A rubber stamp over part of the name. The payee box covers the zone; `truncation=OCCLUSION`; a `stamp_or_watermark` box is added for the stamp.

## 6. Export, versioning and quality control
- Master format: COCO JSON with the attributes above. Derived formats (for example YOLO text files) are generated, never edited by hand.
- Versioned and hashed (SHA-256) with the guideline version. Images are never modified.
- Two independent annotators + an adjudicator. Pilot of 20 images first (guideline v1.0 -> v1.1). QC re-annotation of 10%. Report inter-annotator IoU and attribute agreement per class and per layout.
- Annotation tool must run offline and self-hosted; its licence is to be reviewed before selection.
- Pre-existing 82-image annotation file: usable only after mapping `name`->`payee`, `amount`->`amount_figures`, `acno`->`account_number`; the file's `sign` boxes are **excluded from every export**. The three missing field classes (`bank_name`, `cheque_number`, `amount_words`) would be added in the pilot.
