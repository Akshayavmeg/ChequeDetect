# Implementation decision table: unresolved approvals (draft for review)

Status as of 2026-11-30 (updated after the 20-image annotation pilot). **Nothing below has been purchased, signed, sent, collected, trained, downloaded, installed or deployed.** "Approved" means approved by you for **preparation only**. A row stays **UNRESOLVED** until its owner records a decision; the "Blocks" column says what cannot start until then.

## A. Decisions already taken
| # | Decision | Status | Evidence |
|---|---|---|---|
| A1 | YOLO is the target detector family; PicoDet is not the final solution | Decided | Your instruction |
| A2 | Primary candidates: Ultralytics YOLO (Enterprise) and YOLOX-Nano | Decided | Your instruction |
| A3 | Bounding-box convention: complete usable field regions, with attributes | **Approved** | `05-ANNOTATION-SCHEMA.md` |
| A4 | Eight field classes + **three** distractor classes; **signature entirely out of scope** | **Approved** | `05-ANNOTATION-SCHEMA.md` |
| A5 | A missed detection (`NOT_DETECTED_NEEDS_REVIEW`) is never proof of absence; `FIELD_ABSENT_CONFIRMED` only from an operator or a reviewed layout record | **Approved** | `05-ANNOTATION-SCHEMA.md` section 4 |
| A6 | The 82 development images are feasibility data only | **Approved** | Investigation section 4 |
| A7 | Existing Dual-OCR, the enhancement module and M5-M9 stay untouched; YOLO is a separate experimental component | **Approved** | Investigation section 7 |

## B. Unresolved approvals
| # | Item | Owner (proposed) | Status | Blocks | Prepared document |
|---|---|---|---|---|---|
| B1 | Send the Ultralytics quote request | Project sponsor + counsel | **UNRESOLVED**: draft only, not sent | Any Ultralytics cost/terms decision | `01` Part A |
| B2 | Purchase, sign or accept an Ultralytics Enterprise licence | Finance + counsel + sponsor | **UNRESOLVED**: not authorised | Any use of Ultralytics models beyond reading licence terms | `01` Part B/C |
| B3 | Ultralytics Order Form terms (models named; ONNX deployment; offline operation; post-term rights; scope) | Counsel | **UNRESOLVED** | B2 | `01` Part B items 1-20 |
| B4 | Counsel's opinion on the AGPL position (Ultralytics' stated stance vs the licence text) | Counsel | **UNRESOLVED** | Relying on any Ultralytics code or model without Enterprise | `01`, Investigation 1a |
| B5 | Send the Megvii inquiry (channel to be chosen with counsel) | Counsel / sponsor | **UNRESOLVED**: draft only, not sent | YOLOX pretrained-weight use | `02` |
| B6 | YOLOX **code** provenance (GPL-3.0 allegation, issue 765) and LICENSE text | Counsel | **UNRESOLVED** | Any YOLOX download or install | `03` section 2 |
| B7 | YOLOX **dependencies** (requirements and transitive licences) | Counsel / security | **UNRESOLVED**: requirements not yet read | Any YOLOX install | `03` section 3 |
| B8 | YOLOX **pretrained weights** terms (and COCO/ImageNet terms) | Counsel + Megvii answer | **UNRESOLVED** | Using official weights; otherwise from-scratch (needs counsel approval) | `03` section 4 |
| B9 | YOLOX described as "licence-clean" | Counsel | **NOT PERMITTED** until B6-B8 are closed | Wording in every document | `03` |
| B10 | Privacy impact assessment approval | Data owner, DPO, security, legal | **UNRESOLVED**: draft only | Any new cheque material, capture, upload or processing | `04` |
| B11 | Written authorisation of specimen / test-account materials (per batch) | Data owner | **UNRESOLVED** | Collection | `04` section 2 |
| B12 | Option B: consenting staff writing fictitious content on authorised leaves | Data owner + DPO | **UNRESOLVED** | Handwritten-field data | `04` section 3 |
| B13 | Retention periods and named custodians | Data owner | **UNRESOLVED** | Collection | `04` section 8 |
| B14 | Annotation tool (offline, self-hosted) and its licence review | Security + counsel | **UNRESOLVED** | Annotation pilot | `05` section 6 |
| B15 | Annotation staffing (two annotators + adjudicator) and the 20-image pilot on the existing 82 dev images | Sponsor | **PILOT PACKAGE PREPARED (20 images, pre-annotation, no image viewed); HUMAN ANNOTATION AND ADJUDICATION PENDING (0 of 269 items); staffing UNRESOLVED** | Inter-annotator agreement; any further annotation | `ocr-poc/results/yolo_annotation_pilot/` |
| B16 | Source of `FIELD_ABSENT_CONFIRMED` in the application | Sponsor + product | **APPROVED (2026-11-30): operator-only.** The detector never declares a field absent; a miss is `NOT_DETECTED_NEEDS_REVIEW`; uncertain annotation cases stay `UNCERTAIN` | Phase 5 design (now unblocked) | `05` section 4 |
| B17 | Final detector model choice (Ultralytics nano-size vs YOLOX-Nano) | Sponsor | **DEFERRED to the independent evaluation** | Phase 5 | Investigation 1d |
| B18 | Any deployment or heavy run | Sponsor | **UNRESOLVED**; gate: host available RAM >= 4 GB | Everything after Phase 0 | Investigation 6 |

## B2. New items raised by the pilot (all UNRESOLVED)
| # | Item | Owner (proposed) | Status | Blocks | Evidence |
|---|---|---|---|---|---|
| B19 | Label rule for the payee and printed fields: row-band boxes with `label_in_box` + `printed_label` distractor boxes (recommended) vs writing-zone-only boxes | Sponsor + annotation lead | **UNRESOLVED** | Annotating beyond the pilot | S1: "Pay" label inside the payee box 20/20, "or Bearer" 12/20 |
| B20 | Overlap rule (allow up to 30% of the smaller box; midline row-boundary rule) | Annotation lead | **UNRESOLVED** | Annotation guideline v1.1 | S2/S6: 14 existing overlapping pairs in 11/20 images |
| B21 | Definition of `cheque_number` (top printed serial, else MICR segment; new `zone` attribute) | Annotation lead + product | **UNRESOLVED** | Cheque-number boxes | S3: top serial found in 4/20; MICR-only 14/20; unfound 2/20 |
| B22 | Enum and status additions (`UNKNOWN`, `EXISTING_DEV_DATASET_PILOT_ONLY`, `PENDING_HUMAN` as draft-only, machine-proposal provenance, printed-field `fill_state` guidance) | Annotation lead | **UNRESOLVED** | Guideline v1.1 | S4, S5, S7, S8 |
| B23 | Controlled vocabulary for recording evidence of confirmed-absent fields | Annotation lead + compliance | **UNRESOLVED** | Any `FIELD_ABSENT_CONFIRMED` ground truth | S9 |
| B24 | Treat the existing 82 boxes as `LEGACY_UNADJUDICATED`; re-check the 20 pilot images, then a 10% sample | Annotation lead | **UNRESOLVED** | Using the existing boxes for any training | S10 |
| B25 | Next pilot step: annotate the three distractor classes and the tolerance QC check | Sponsor | **UNRESOLVED** | Guideline v1.1 | S11, S12 |
| B26 | **Who may look at cheque images for annotation.** I did not view images (your rule: no cheque image to external services, local/offline only; a hosted model viewing pixels would send them out). Options: human annotators only (recommended), or an explicit decision on whether assistant-based visual review is acceptable under the dataset's terms | Data owner + DPO + legal | **UNRESOLVED** | Visual annotation and adjudication | `ocr-poc/results/yolo_annotation_pilot/PILOT_QUALITY_REPORT.md` section 0 |
| B27 | **(Update: the smoke test PASSED in WSL Ubuntu on Linux: random-weight YOLOX-Nano, 912,159 parameters, CPU forward pass completed; see `YOLOX-WSL-VERIFICATION-REPORT.md`. The Windows-side block below is unchanged and nothing was done about it.)** PyTorch is blocked on the workstation by Windows Application Control (Smart App Control, Code Integrity policy {0283ac0f-...}, error 4551 on `torch_python.dll`).** YOLOX source and dependencies are installed in an isolated environment, but the model cannot be initialised. Options: allow-list PyTorch (IT/security), run the smoke test in a Linux container/WSL (needs separate approval), or another approved environment. **No bypass was attempted.** | IT/security + sponsor | **UNRESOLVED** | The YOLOX smoke test and any later training/export | `YOLOX-INSTALLATION-REPORT.md` section 4 |
| B28 | YOLOX has been **installed for a technical check under explicit instruction** (commit `6ddff48`, no weights). B6 (code provenance), B7 (dependencies) and B8 (weights) remain **UNRESOLVED**; YOLOX remains "unreviewed", not licence-clean | Counsel | **UNRESOLVED** | Any use beyond the smoke test | `YOLOX-INSTALLATION-REPORT.md` sections 5-6 |

## C. What each phase needs before it may start
| Phase | May start only when |
|---|---|
| 0 Decisions | (this table) |
| 1 Guideline pilot (annotation of existing dev images only) | B14, B15 (staffing), B26 decided; B19-B25 decided before guideline v1.1; no new images needed |
| 2 New data collection | B10, B11, B12 (if used), B13 approved; annotation tool approved |
| 3 Feasibility baselines | YOLOX path: B6-B8 closed (or counsel approves from-scratch training); Ultralytics path: B2-B4 closed. Data from Phase 1-2 only |
| 4 Independent evaluation | Frozen new test set exists (Phase 2) |
| 5 Experimental service | Phases 3-4 reported; B16 and B17 decided; RAM gate B18 |
| 6 Wider use | Separate approval; M5-M9 and Dual-OCR unchanged |

## D. Restrictions in force (from your instructions)
No purchase, signature or acceptance of any licence; no vendor or legal communication sent; no new cheque images collected, uploaded or processed; no model training or download; no package installation; no change to the application, database, containers or flags; no deployment; Dual-OCR and M5-M9 untouched; signature-related functionality and annotation out of scope.
