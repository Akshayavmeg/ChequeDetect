# YOLO annotation pilot package (schema v1.0): 20 of the 82 development images

**Pre-annotation, pending human review. Not training data, not evaluation data.** Signature is excluded entirely. No image was viewed, copied, uploaded or generated; nothing was trained, downloaded, installed or deployed.

| File | Contents |
|---|---|
| `selection.json` | The 20 selected development images (fixed seed and bank quotas), hashes, staging paths (read-only, outside OneDrive) |
| `annotations_v1.0_pilot.coco.json` | COCO package: 8 field + 3 distractor categories, 141 boxes with provenance (100 existing human boxes, 41 unverified machine proposals), per-image field states (`PRESENT` 141, `UNCERTAIN` 19, `FIELD_ABSENT_CONFIRMED` 0), attributes `PENDING_HUMAN` |
| `qc_results.json` | All automatic evidence (counts, indices and boxes; no cheque text) |
| `validation_result.json` | Validator output (0 structural problems; 141 x 5 attributes pending) |
| `adjudication_log.csv` | 269 queue rows, all `PENDING_HUMAN`, with blank columns for two annotators and the adjudicator |
| `PILOT_QUALITY_REPORT.md` | Quality and consistency report |
| `PER_CLASS_ANNOTATION_COUNTS.md` | Counts per class, missing and uncertain cases |
| `DISAGREEMENT_AND_ADJUDICATION_REPORT.md` | Evidence disagreements, the adjudication queue and the human procedure |
| `SCHEMA_ISSUES_AND_RECOMMENDED_CORRECTIONS.md` | 13 schema issues with recommended corrections (B19-B25) |
Scripts: `ocr-poc/scripts/yolo_pilot_build.py` (rebuilds everything from frozen inputs, hash-checked) and `yolo_pilot_validate.py` (`--selftest` available).
