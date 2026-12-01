# Counsel review checklist: YOLOX-Nano (draft)

**Status of YOLOX: NOT licence-clean.** It must not be described as licence-clean, "safe" or "cleared" in any document, message or decision until every item marked **Blocking** below is closed in writing by counsel. This checklist prepares that review; it is not legal advice and reaches no legal conclusion.

How to use: counsel (or a delegated reviewer) completes the "Finding" and "Evidence" columns from the **original** documents and the repository at a pinned commit, and signs at the end. Evidence from this project's research so far was gathered through a fetch helper and is summarised, not authoritative.

## 1. Scope to pin before reviewing
| Item | To record |
|---|---|
| Repository and commit | `Megvii-BaseDetection/YOLOX` at commit [hash], date [date] |
| Release / tag of the weights under review | e.g. `0.1.1rc0` assets `yolox_nano.pth`, `yolox_tiny.pth` (and legacy `0.0.1` storage release) |
| Intended use | Internal, on-premises, closed system; training on our own data; ONNX export; no distribution to third parties |
| Intended initialisation | One of: (A) official weights, (B) train from scratch, (C) our own pretraining on terms-verified data, (D) not used |

## 2. Code licence and provenance
| # | Question | Evidence known so far | Finding | Blocking? |
|---|---|---|---|---|
| 2.1 | Read the full LICENSE text at the pinned commit. Is it the unmodified Apache License 2.0? | README label "Apache-2.0"; issue 1915 says the code is Apache 2.0; **the LICENSE file was not readable** in our research | | **Yes** |
| 2.2 | Is there a NOTICE file or third-party notice list? Are copyright headers consistent? | Not read | | Yes |
| 2.3 | **GPL-3.0 provenance (issue #765).** At the pinned commit, do `augment_hsv`, `box_candidates` and `random_perspective` (and any other file) still contain code derived from GPL-3.0 YOLOv5? Compare the history around PR #781 | Maintainers acknowledged the violation (2021), said code would be removed; a member said PR #781 "fixes all the violation"; the issue was closed; **removal not confirmed from the pages read** | | **Yes** |
| 2.4 | Scan the whole repository for other vendored or copied code with a different licence (file headers, copied functions) | Not done | | Yes |
| 2.5 | If any problematic code remains: is replacement by our own implementation acceptable, and who certifies it? | | | Yes if 2.3 fails |

## 3. Dependencies
`requirements.txt` and `setup.py` **could not be read** in our research. Obtain them at the pinned commit and complete this table for every direct and transitive runtime dependency we would install (training, ONNX export, inference):
| Dependency (name, version) | Licence | Copyleft or non-commercial? | Acceptable? | Notes |
|---|---|---|---|---|
| [to be listed from the pinned requirements] | | | | |
Also check: bundled binary components in wheels (for example video codecs in image libraries), build-time tools, and the ONNX runtime used for inference. **Blocking:** an unreviewed dependency list.

## 4. Pretrained weights
| # | Question | Evidence known so far | Finding | Blocking? |
|---|---|---|---|---|
| 4.1 | What licence governs `yolox_nano.pth` (and `yolox_tiny.pth`)? | **None stated** in README or release notes; issues 1915 and 1865 ask and show **no maintainer answer** | | **Yes** |
| 4.2 | Does the Apache-2.0 code licence extend to the weights? (Counsel's view; do not assume.) | Not established | | **Yes** |
| 4.3 | What data were the Nano weights trained on, and do those dataset terms pass through (COCO terms of use; ImageNet terms of access)? | Not stated; mmdetection notes the Nano result depends on pre-training weights; **COCO and ImageNet terms could not be read** | | **Yes** |
| 4.4 | Is fine-tuning on our data and private internal commercial use permitted? Any attribution duties? | Not stated | | **Yes** |
| 4.5 | Options if 4.1-4.4 stay unresolved: (B) train from scratch; (C) pretrain on data whose terms counsel has verified; (D) do not use YOLOX. Which is approved? | | | Decision |
| 4.6 | Obtain a written statement from Megvii (see `02-MEGVII-INQUIRY-DRAFT.md`) | Draft prepared, not sent | | Recommended |

## 5. Training, deployment and redistribution
| # | Question | Finding |
|---|---|---|
| 5.1 | Does Apache-2.0 allow training our own model with the code on our data and keeping the model private? | |
| 5.2 | Does Apache-2.0 allow ONNX export and closed internal deployment without publishing source? | |
| 5.3 | We do not distribute the software or models to third parties. Does anything change if affiliates, contractors or a future product use it? Notice and attribution duties if redistribution ever occurs | |
| 5.4 | Patent provisions of Apache-2.0 (grant and termination on litigation): any internal concern? | |
| 5.5 | Trademarks, naming and attribution in our documentation | |
| 5.6 | Export-control or sanctions considerations for the code and weights (origin of the vendor) | |

## 6. Comparison input for the decision
Counsel's findings feed the implementation decision table (`06-IMPLEMENTATION-DECISION-TABLE.md`). A "pass" on code does not by itself clear the weights, and vice versa: each dimension is decided separately.

## 7. Sign-off
| Role | Name | Date | Outcome (Cleared / Cleared with conditions / Not cleared) | Conditions |
|---|---|---|---|---|
| Reviewing counsel | | | | |
| Information security | | | | |
| Project owner | | | | |
Until this table is signed, YOLOX remains "unreviewed".
