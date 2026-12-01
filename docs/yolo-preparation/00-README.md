# YOLO field-localisation preparation pack (drafts for review)

Prepared 2026-11-30. **Drafts only.** Nothing was purchased, signed, sent, collected, trained, downloaded, installed, modified or deployed. The running application, database, containers and feature flags were not changed. Signature functionality is out of scope.

| File | Contents |
|---|---|
| `01-ULTRALYTICS-QUOTE-REQUEST-DRAFT.md` | Quote-request letter (not sent) + 20-item Order Form checklist + approvals needed |
| `02-MEGVII-INQUIRY-DRAFT.md` | Technical/licensing inquiry about the YOLOX weights, code provenance and dependencies (not sent) |
| `03-COUNSEL-REVIEW-CHECKLIST-YOLOX.md` | Counsel checklist for code, provenance, dependencies, weights, training, deployment; sign-off table. YOLOX is **not** licence-clean until it is signed |
| `04-PRIVACY-IMPACT-ASSESSMENT-DRAFT.md` | Privacy impact assessment and data-collection proposal (authorised specimens / test-account materials only) |
| `05-ANNOTATION-SCHEMA.md` | Final annotation schema: box convention, 8 classes + 3 distractors, exact attribute values, absent vs not-detected states, worked examples |
| `06-IMPLEMENTATION-DECISION-TABLE.md` | Decisions taken and unresolved approvals (B1-B18) with what each blocks |
Pilot package (20 development images, pre-annotation, human review pending): `../../ocr-poc/results/yolo_annotation_pilot/`.
Background: `../YOLO-FIELD-LOCALISATION-INVESTIGATION.md` (revision 3).
| `YOLOX-INSTALLATION-REPORT.md` | Isolated YOLOX-Nano installation and verification (PyTorch blocked by Windows Application Control; no weights; not ready for cheque detection) |
| `YOLOX-WSL-VERIFICATION-REPORT.md` | YOLOX-Nano runtime verification in WSL Ubuntu: random-weight model, 912,159 parameters, CPU forward pass completed; no weights; not ready for cheque detection |
Where documents differ, `05` and `06` take precedence.
