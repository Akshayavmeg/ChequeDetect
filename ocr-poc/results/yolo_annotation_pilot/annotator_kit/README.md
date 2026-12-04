# Offline annotator kit (pilot, 20 images): BLANK

Status: **PENDING_HUMAN_ANNOTATION.** Nothing in this folder has been annotated. No machine proposal or existing box is pre-filled, so the two annotators stay independent.

1. Annotator A and annotator B each take their own copy of `annotator_?_BLANK.csv` and fill it **offline on the company machine**, looking at the staged images listed in `../selection.json` (never upload an image anywhere). One row per box; for a field with no box set `state` to FIELD_ABSENT_CONFIRMED or UNCERTAIN. Signature is not a class. Notes must not contain personal data or transcriptions.
2. `python -I ocr-poc/yolo/b2_annotation_workflow.py compare --images images.json --a A.csv --b B.csv --queue queue.csv --report agreement.json` validates both files and writes the adjudication queue.
3. The adjudicator fills `queue.csv` decisions as rows in a third CSV in the same format (one row per disputed box, or an absence confirmation), then `finalize ... --adjudicator ADJ.csv --out final.coco.json` exports only boxes confirmed by two annotators (or adjudicated). Absence needs both annotators AND the adjudicator AND a `layout_family` filled in `images.json`.
4. Anything not exported stays pending. Training uses only the exported file.
