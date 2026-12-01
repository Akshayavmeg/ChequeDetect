# YOLO field localisation: revised decision document (revision 3)

> **Revision 3 (2026-11-30)** applies your corrections. YOLOX is **not** described as licence-clean until code provenance, dependencies and weight terms are reviewed. Signature detection and annotation are out of scope. The distractor classes are now **three**. A missed detection is not proof that a field is absent (two separate states). The dataset plan uses only company-authorised, privacy-approved physical specimens or test-account materials. The final schema and the preparation drafts are in `docs/yolo-preparation/` (start with `00-README.md`); where they differ from this file, **they take precedence**.

Date: 2026-11-30. Status: **for approval. Nothing was trained, downloaded, installed, modified or deployed.** The running application, database, containers and feature flags were not touched. No sealed-30 image was opened.

Evidence labels: **[measured]** from files or runs in this repository; **[sourced]** read from a web page this session (links at the end); **[estimate]** my arithmetic or judgement; **[unverified]** not confirmed: must be checked before relying on it. **This is not legal advice**: the licence findings need confirmation by the company's counsel from the original documents.

## 0. Your decisions as applied, and what changed from revision 1
| Your decision | How it is applied here |
|---|---|
| 1. YOLO is the target detector; PicoDet is not the final solution | PicoDet is dropped as a candidate. |
| 2. Compare Ultralytics YOLO Enterprise and YOLOX-Nano; code, pretrained-weight, training and deployment licensing separately | Section 1 (a four-way table per candidate; the repository licence is **not** assumed to cover weights). |
| 3. Boxes around complete usable field regions, printed and handwritten | Section 2 (replaces the earlier "handwriting-only" proposal). |
| 4. All eight classes | Section 2. |
| 5. Layouts, absent/partial fields, bank formats, scan vs photo | Section 3. |
| 6. The 82 development images are feasibility data only | Section 4 (no general-purpose claim). |
| 7. New privacy-approved collection and annotation plan | Section 5. |
| 8. Preserve Dual-OCR and M5-M9 | Section 7. |
| 9. Do not train, download, install, modify or deploy | Honoured. |
Correction to revision 1: the existing boxes for payee, date and amount are **complete field-region boxes** (for example the payee box spans 96% of the page width and includes the printed labels). Under the corrected strategy that is the intended convention, not a defect; whether the conventions are applied consistently still has to be confirmed visually in the pilot (only box geometry was measured).

---
## 1. Licensing: Ultralytics YOLO Enterprise vs YOLOX-Nano
How this was gathered: pages were read through a fetch helper that summarises, and several originals could not be read (listed per row). **Counsel must confirm from the original documents.**

### 1a. Ultralytics YOLO (YOLO11 / YOLO26 / v8) with the Enterprise licence
| Dimension | Finding | Status |
|---|---|---|
| **Code** | AGPL-3.0 for the open-source code. Ultralytics states that "internal business tools or private company applications" and "SaaS platforms, APIs, or cloud systems that use YOLO behind the scenes" need the Enterprise licence, and that AGPL compliance means "publicly releasing the complete corresponding source code for the entire derivative work". **Tension to flag for counsel:** the AGPL text itself says running a program without conveying it carries no conditions (s.2) and network interaction is not "conveying" (s.0); the network-source obligation (s.13) applies to *modified* versions. Ultralytics' marketing position is stricter than the licence text. The project should follow Ultralytics' stated position or obtain counsel's written opinion. | **[sourced]** ultralytics.com/license, /legal/agpl-3-0-software-license. The repository LICENSE file could not be read (503). |
| **Pretrained weights** | Terms of Service s.5.1: Ultralytics YOLO Models are available under two frameworks, "Open-source use: ... AGPL-3.0" or "Commercial use: ... the applicable Ultralytics commercial license". No page names a specific checkpoint (e.g. a nano `.pt` file) or its licence. Enterprise terms: "Models" are "Ultralytics YOLO models, whether pre-trained by the Company or made available ... to train" and **only models listed in the Order Form are covered**; "Future YOLO Models are not automatically included" (s.1.11, 1.17, 2.4). | **[sourced]**; checkpoint-level licence **not stated**. |
| **Training** | "The AGPL-3.0 License covers the training code and the models produced by that training code." "Using custom-trained or fine-tuned YOLO models in a proprietary or commercial setting" is listed as needing Enterprise. Under the Enterprise licence the licensee owns "any custom trained Models created ... using the Software" (excluding the underlying software and models, s.8.2). **After the Term, continued use is subject to AGPL-3.0** (s.2.5): the copyleft exemption lasts "solely during the Term". Third-party datasets: "Ultralytics does not own, license, or grant you any rights to any Third-Party Dataset" (ToS 11.6): the dataset licences of any COCO-style pretraining are the project's responsibility. | **[sourced]** |
| **Deployment** | Listed as needing Enterprise: deploying "through a SaaS platform, API, or other private system" and embedding "in hardware, edge devices, or commercial products". **Running an exported ONNX file without the Ultralytics package is not addressed on any page read.** Enterprise licence: no distribution/sublicensing to third parties (s.2.3); the licence is "only granted to Licensee"; "not a software-as-a-service offering" (s.2.4). | **[sourced]**; ONNX case **not stated** |
| **Enterprise licence terms** | Annual **Base Fee** plus a Production licence; "internal business" deployments count as production ("deployments for Licensee's own internal operational processes", s.1.15). **Term-limited** (Initial Term on the Order Form, **auto-renews yearly**), **not perpetual**; fees non-refundable; renewal increases up to 5% (s.10.3). Scope is set by users/instances/business units (s.1.9). **Prices are not published**; commercial terms are confidential. | **[sourced]**; Order-Form details **not stated** |
| **Exit risk** | If the licence lapses, use falls back to AGPL-3.0. A lapse, a price change or a model not listed in the Order Form forces retraining on another model. Plan an exit path (section 1d). | derived from the above |
| **What we must obtain** | A written quote and draft Order Form naming exact models (nano and one size up), the deployment scope (internal, on-premises, number of instances), confirmation that **exported ONNX deployment of a model trained under the licence is covered**, the licence of the official pretrained checkpoints used, and the post-Term position for models already trained. | open |

### 1b. YOLOX-Nano (Megvii-BaseDetection/YOLOX)
| Dimension | Finding | Status |
|---|---|---|
| **Code** | Repository labelled **Apache-2.0**; issue 1915 also states the code is under Apache-2.0. **Third-party code issue:** in 2021 the Ultralytics founder alleged YOLOX copied GPL-3.0 YOLOv5 code in `yolox/data/data_augment.py` (`augment_hsv`, `box_candidates`, `random_perspective`). Maintainers replied they were "aware of the violation" and would remove the code; a member said PR #781 "fixes all the violation"; the issue was closed. **Whether the current code still contains it is not confirmed.** | LICENSE file **not read** (503); issue pages **[sourced]**. Code audit of the current files: **open**. |
| **Pretrained weights** | Official `yolox_nano.pth` is a GitHub **release asset**; **no licence is stated** for it in the README or release notes. Issue 1915 (opened 2026-11-02) asks exactly this for Nano and S; issue 1865 asks for Tiny/S; **neither has a maintainer reply**. Pretraining data for the Nano checkpoint is **not stated**; an mmdetection note says Nano cannot be reproduced "due to the need for pre-training weights". Apache-2.0 on the code does not by itself grant rights in the weights. | **[sourced]**; weights licence **not stated** |
| **Training** | No restriction on training your own model with the code is stated in the README. The licence of any COCO/ImageNet-derived initialisation is a separate matter (COCO and ImageNet terms could not be read this session). | COCO/ImageNet terms **[unverified]** |
| **Deployment** | README documents ONNX export, ONNXRuntime, TensorRT, ncnn, OpenVINO; **no restriction stated** on exporting or closed deployment. Apache-2.0 permits private use without publishing source (standard terms; confirm with counsel). | **[sourced]** |
| **Published facts** | YOLOX-Nano: 0.91M parameters, 1.08 GFLOPs at 416, COCO val AP 25.8 (the older checkpoint lists 25.3). Tiny: 5.06M, 6.45 GFLOPs, AP 32.8. | **[sourced]** README |
| **What we must obtain** | (i) A written answer from Megvii or counsel on the official weights; **or** do not use them: train from our own data, or pretrain the backbone ourselves on a dataset whose terms we have verified. (ii) A diff-level check that current `data_augment.py` has no GPL-3.0 code, or replace those functions with our own code. (iii) Verified COCO/ImageNet terms if any initialisation derived from them is used. | open |

### 1c. Head-to-head
| | Ultralytics YOLO + Enterprise | YOLOX-Nano |
|---|---|---|
| Procurement | Needed (quote, Order Form, annual fee, renewal) | None |
| Code obligations | Enterprise terms (internal use covered if the Order Form says so) | Apache-2.0 notices; GPL-3.0 provenance to verify |
| Pretrained weights | Covered if listed in the Order Form; checkpoint licence to confirm | **Unresolved**: no stated licence |
| Trained-model ownership | Licensee owns custom-trained models (s.8.2) but AGPL applies after the Term | Ours, subject to the init-weights question |
| Deployment | ONNX case not addressed: must be written into the Order Form | No restriction stated |
| Vendor lock-in / exit | Term-limited; fallback is AGPL; future models not included | None |
| Accuracy / tooling | Mature tooling; small-model accuracy **[unverified]** here | Small (0.91M); tiny datasets may need a good initialisation |

### 1d. Recommendation
- **Recommended first model to prototype: YOLOX-Nano**: no procurement dependency and ONNX deployment. It is **not licence-clean until three reviews are complete** (code provenance, dependencies, pretrained-weight terms: see `docs/yolo-preparation/03`), and nothing is prototyped until those clear or the counsel-approved route (training from scratch) is chosen. It is used **only with an initialisation we are cleared to use** (own training from scratch for the feasibility run; the official weights only after a written answer). Input 1024 x 512.
- **Recommended production candidate to price in parallel: Ultralytics YOLO, nano size (and one size up as a fallback), under the Enterprise licence.** Obtain the quote now. Name the exact models in the Order Form (a newer release is not covered automatically). Adopt it only if, on the same independent evaluation, it is clearly better *and* the licence terms in 1a are satisfied in writing.
- **The final model is chosen after the independent evaluation, not before.** What would change this: a written no-weights-licence answer from Megvii (favours Ultralytics), counsel's finding that the GPL provenance cannot be cleared (excludes YOLOX), or a quote that fails the ONNX/exit terms (excludes Ultralytics).
- Keep the detector behind an ONNX interface so either can be swapped without touching the pipeline.

---
## 2. Annotation schema (complete usable field regions)
**Region rule.** One axis-aligned box per field instance enclosing the **complete usable field region**: the full area that holds or is reserved for the value, including its printed frame, ruling, grid or printed value text, and all handwriting including overflow. A character of the value must never be clipped. The box must not include another field's region. Printed label words ("Pay", "Rupees", "or Bearer", "A/c No.") are included only when they lie inside the field's own printed frame or ruled zone; label inclusion is recorded as an attribute so crops can be adjusted without re-annotation.

**Classes (eight, semantic, position-independent)**
| Class | Region definition | Typical content |
|---|---|---|
| `bank_name` | Printed bank name/logo area identifying the issuing bank | printed |
| `cheque_number` | Printed cheque serial number (top printed number; the MICR copy is a separate `micr_band` distractor class) | printed |
| `date` | The whole date zone including the printed DD/MM/YYYY grid | handwritten (or printed) |
| `payee` | The whole payee zone: the ruled line/area after "Pay" up to "or Bearer", including overflow | handwritten (or typed) |
| `amount_figures` | The numeric amount zone including the rupee frame | handwritten (or printed) |
| `amount_words` | The words zone ("Rupees ..."), one box covering all lines when contiguous | handwritten (or typed) |
| `ifsc` | Printed IFSC text area | printed |
| `account_number` | Printed account number text area | printed |
**Three** distractor classes, annotated but not used downstream: `printed_label`, `micr_band`, `stamp_or_watermark`. They reduce false detections on printed furniture. **Signature is entirely out of scope**: it is neither a class nor a distractor, is not annotated, detected or used, and verification stays on hold.

**Per-instance attributes (not extra boxes)**
`writing_type` (printed / handwritten / mixed), `fill_state` (empty / partial / complete / overflow / crossed_out), `label_in_box` (yes/no), `lines` (1-3), `truncated` (cut by the image edge), `legibility` (clear / poor / unreadable), `confidence_note`. **Image-level:** `capture` (flatbed / MFD / CTS scanner / phone photo / other), `dpi_or_resolution`, `orientation` (0/90/180/270 + skew), `bank`, `layout_family` (e.g. CTS-2010, legacy, corporate, multi-city), `language(s)`, `quality` (good / degraded / severe), optional `page_quad` (four corners; photographs).

**Absent vs empty vs partial (three different states)**
- **Absent from this layout:** no box, plus an image-level flag `field_absent[class]`.
- **Present but empty:** box on the empty zone with `fill_state=empty`. The detector can then say the field exists but has no content.
- **Partial or truncated:** box on what is present, `fill_state=partial` or `truncated=true`.
- Multi-line amount in words: one box when lines are contiguous, otherwise several boxes sharing an instance id.

**Formats and tooling.** Master in COCO JSON (all attributes), YOLO txt exports derived from it; frozen, versioned and hashed. Annotation in an offline, self-hosted tool (for example CVAT or Label Studio; licences **[unverified]**): no cheque image leaves the machine. Two independent annotators + an adjudicator; guideline with worked examples; 10% re-annotation for QA; inter-annotator IoU reported per class and per layout.

---
## 3. How the detector handles variation
| Situation | Design | How it is measured |
|---|---|---|
| **Variable layouts** | Classes are defined by meaning, never by position; training data spans many layout families; no assumption of fixed coordinates; a layout the detector has not seen is expected to degrade, so this is tested explicitly | Per-layout AP; **leave-one-layout-out** evaluation; unseen-layout subset in the test set |
| **Absent fields** | Per-class score thresholds chosen on validation to a stated trade-off between missed fields and false detections; a missing detection is reported as **`NOT_DETECTED_NEEDS_REVIEW`**, which is *not* proof of absence; **`FIELD_ABSENT_CONFIRMED`** is a separate state that only an operator confirmation or a reviewed layout record can set (never the model alone); the existing fields-needs-manual-review path stays | False detections per image where the field is absent; missed-field rate where present |
| **Empty and partial fields** | `fill_state` and `truncated` attributes train and evaluate separately; empty zones are detected as zones | Recall by `fill_state`; truncated-box IoU |
| **Different bank formats** | `bank` and `layout_family` metadata; minimum counts per family; the bank-name class is detected independently of field positions | Per-bank and per-family metrics; unseen-bank test |
| **Scans vs photographs** | `capture` attribute; photographs include perspective, lighting, backgrounds; a page-quad step (rectify to a canonical cheque) runs before field detection when the skew is large; scale normalised by page width; resolution 1024 x 512 so the smallest field (IFSC) stays readable; existing image-quality assessment gates the input | Separate scan and photo results; quad-corner error; field AP on rectified vs raw |
| **Detector confidence** | A detection score is **not** a probability of correctness; it is calibrated per class on held-out data before any threshold is treated as meaningful | Reliability curves on the held-out test set |

---
## 4. The existing 82 development images: feasibility data only
They are **not** claimed sufficient to train a general-purpose cheque detector.
- **Boxes [measured]:** five usable classes, 82 each: `date`, `amount` (figures), `ifsc`, `acno`, `name` (payee). A sixth set of boxes in the file (`sign`, signature) is **excluded from every use**: signature is out of scope. **No boxes** for `bank_name`, `cheque_number`, `amount_words`.
- **Layout [measured]:** four banks (Axis 64, Canara 7, ICICI 6, Syndicate 5); all five image sizes are about 2365 x 1065-1100 px; field centres vary by only about 0.5-1.9% of the page except the IFSC, which moves with the bank: effectively **one standard layout**. A detector would learn positions.
- **Absent, empty, partial, photographed, damaged, other layouts:** **zero examples.**
- **Reuse limits:** the 40 labelled were used for model selection; the sealed 30 were consumed once (M3.7) and remain off-limits.
- **Allowed uses:** (1) pilot the guideline and add the three missing classes on a first 20 of these images; (2) a smoke-level training run to validate the tooling, with grouped cross-validation, labelled "development feasibility only"; (3) nothing else. No accuracy figure from these images may be presented as evidence of general performance.

---
## 5. New privacy-approved data collection and annotation plan
**Principles.** On-premises only; no cloud annotation; no external OCR or services; **no real customer cheques or personal banking data** (the project rule is synthetic or consented records only); real cheque stock with fictitious content, no generated cheque images.
1. **Approvals first (Phase 0):** a privacy impact assessment; written consent forms; retention and deletion rules; named data owner; access control and an access log; approval from legal/compliance.
2. **Sources (only company-authorised, privacy-approved physical material):** (a) specimen cheque leaves authorised for this use; (b) physical leaves from company test accounts. Filling a leaf with fictitious payees, amounts and dates by hand by consenting staff is a **proposal that needs explicit approval** (see the privacy impact assessment, `docs/yolo-preparation/04`). **No customer data and no generated synthetic cheque images.** Printed account numbers, IFSC and MICR must belong to specimen, test or company accounts, never to a private individual's account.
3. **Coverage targets [estimate]:** >= 10 bank/layout families (including non-CTS and different languages) with >= 40 training, >= 10 validation and >= 15 test images each; >= 30 distinct writers and several pens; >= 25% phone photographs (varied lighting, backgrounds, skew); scans from at least three device types; >= 15% degraded images; >= 10% with empty, partially filled, crossed-out or absent fields. Planning total about 600-800 images, to be revised after the pilot's inter-annotator results.
4. **Independent test set:** collected in separate sessions with different writers, annotated by different people, with an unseen-layout subset; hashes frozen; read-only; never used for any decision.
5. **Text labels (for the OCR engines):** a separate transcription pass on the test set, with `?` marking unreadable parts, reviewed by two people.
6. **Handling:** pseudonymous image ids; original images read-only with hashes; annotation files versioned; raw OCR output and operator corrections stored separately in later phases; deletion on the retention schedule.

---
## 6. Training configuration, CPU and RAM (proposed; nothing started)
- **YOLOX-Nano:** input 1024 x 512 (letterbox), 8 target + 3 distractor classes, SGD with warm-up and cosine schedule, 150-300 epochs with early stopping on validation per-class AP; photometric (brightness, contrast, blur, JPEG, noise) and geometric (rotation +-8 degrees, scale 0.6-1.4, perspective, translation) augmentation; no mosaic that fabricates impossible layouts without review; grouped cross-validation by writer and layout; ONNX FP32 export.
- **Ultralytics (only if licensed):** same input, classes, splits, augmentation intent and evaluation, so the comparison is fair.
- **CPU/RAM [estimate]:** YOLOX-Nano at 1024 x 512 is about 3.3 GFLOPs (1.08 GFLOPs at 416 scaled by pixel count); on this i5-1334U with 2 threads about 0.1-0.4 s per page and +50-200 MB. Ultralytics nano-size figures are **[unverified]**. Measured context: PP-OCRv5 recogniser about 0.2 s per crop; the experimental service peaked about 0.8 GB with 3 models and 6 variants. Everything runs inside the existing 3 GB container cap, and no deployment while host available RAM is below 4 GB.

---
## 7. OCR integration and preservation of existing features
Original image -> image quality assessment -> (page quad if needed) -> **YOLO detector (localisation only)** -> per-field crops (coordinates mapped back to the original) -> OpenCV variants (original, resize, deskew, denoise, contrast, adaptive threshold with the stroke-loss guard) -> engines -> field-wise side-by-side -> existing validation -> operator confirmation.
- **Engines:** PP-OCRv5, PP-OCRv6 Small, Tesseract 5.5 (printed fields, single-line segmentation with character whitelists), and one more offline engine (docTR is the leading candidate; offline weights and their licence **[unverified]**; TrOCR-base already measured here as worse and memory-heavy).
- Raw outputs stay separate per engine/variant/crop; raw confidence is never compared across engines; calibration needs the independent labelled data.
- **Preserved:** the active Dual-OCR and the enhancement module are not modified; M5-M9 logic and thresholds are untouched; YOLO would be a separate experimental service behind its own flag (default off), no automatic approval, rejection or payment, originals unchanged.

---
## 8. Independent evaluation (fixed before any run)
Detection per class and per layout (precision, recall, AP at IoU 0.5 and 0.75, **missed-field rate**, **false detections per image**, absent-field false positives, crop coverage of the full field region); OCR per field, engine and variant (exact match, CER, presence; paired McNemar, bootstrap intervals, Wilson intervals; a small list of pre-registered primary contrasts); processing time per stage and peak RAM. **No improvement claim without the independent test set.**

---
## 9. Phases (each needs your approval) and decisions needed
| Phase | Work |
|---|---|
| 0 | Decisions and approvals: Ultralytics quote and Order Form (models, ONNX, internal on-prem scope); written weights answer or counsel's opinion for YOLOX plus the GPL-provenance check; privacy impact assessment; consent and staffing |
| 1 | Annotation guideline v1, offline tool, 20-image pilot on the 82 dev images (add the 3 missing classes), inter-annotator agreement |
| 2 | Collect and annotate the new training set and, separately, the independent test set |
| 3 | Feasibility baselines (YOLOX-Nano; Ultralytics if licensed) on development data with grouped CV; benchmark CPU/RAM; exploratory report only |
| 4 | Independent evaluation on the frozen test set |
| 5 | Isolated experimental service (detector + crops + variants + engines), own flag off by default, audited storage |
| 6 | Go/no-go for wider use (separate approval) |
**Decisions needed now:** (1) approve requesting the Ultralytics quote and Order Form terms; (2) approve contacting Megvii/counsel about the YOLOX weights and the GPL-provenance check; (3) approve the privacy impact assessment and the section 5 collection sources; (4) confirm the region convention in section 2 (complete field region with attributes).

---
## Sources
- Ultralytics: https://www.ultralytics.com/license ; https://www.ultralytics.com/legal/agpl-3-0-software-license ; https://www.ultralytics.com/legal/terms-of-service (read in part) ; https://www.ultralytics.com/legal/enterprise-software-license (read in part, dated 2026-11-23) ; https://docs.ultralytics.com/help/FAQ/ ; https://docs.ultralytics.com/help/contributing
- YOLOX: https://github.com/Megvii-BaseDetection/YOLOX (README, model tables) ; issues https://github.com/Megvii-BaseDetection/YOLOX/issues/1915 , /1865 , /765 ; LICENSE (https://github.com/Megvii-BaseDetection/YOLOX/blob/main/LICENSE): **could not be read this session**
- mmdetection YOLOX configs note on Nano pretraining: https://github.com/open-mmlab/mmdetection/tree/main/configs/yolox
- docTR / EasyOCR repositories: https://github.com/mindee/doctr ; https://github.com/JaidedAI/EasyOCR
- **Not read (unverified):** COCO terms of use, ImageNet terms of access, the mmdetection LICENSE, the Ultralytics repository LICENSE, the Ultralytics pricing page.
- In-repo evidence: `ocr-poc/results/idrbt/` (REPORT, localisation_report.json), `ocr-poc/results/eval30/`, `ocr-poc/results/dual_ocr_runs/RESULTS.md`, `trocr-poc/README.md`, `cheque_annotations.csv` (hash verified against the frozen manifest).
