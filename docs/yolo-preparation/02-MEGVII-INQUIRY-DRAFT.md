# Megvii / YOLOX technical and licensing inquiry (draft)

**DRAFT. NOT SENT.** For review by authorised MassMutual stakeholders and counsel before anything is sent. Do not include confidential project information, cheque data, or personal data. Decide the channel with counsel: a public GitHub issue is visible to everyone, so a **direct email to a Megvii legal/open-source contact** is preferred if one can be found. [Placeholder: sender, contact, company.]

---
**To:** Megvii-BaseDetection YOLOX maintainers / Megvii open-source licensing contact
**From:** [Name, role, company, email]
**Subject:** Licence of the official YOLOX pretrained checkpoints, and status of third-party code in the repository

Hello,

We are evaluating YOLOX-Nano for an internal, on-premises object-detection use case (localising printed regions on document images). We would like to rely only on terms that are written down, so we have a few specific questions. We have not used the pretrained weights and we have not redistributed anything.

**A. Pretrained checkpoints**
1. What licence applies to the official pretrained checkpoints, for example `yolox_nano.pth` and `yolox_tiny.pth` published as release assets (release tag 0.1.1rc0 and earlier storage releases)? The repository code is Apache-2.0, but we cannot find a statement that the same licence covers the weights. Open issues #1915 and #1865 ask the same question and do not show an answer.
2. May the checkpoints be used (a) for fine-tuning on our own data, (b) inside a closed, internal commercial system, and (c) in derived models that we keep private? Is any attribution required?
3. On what data were the Nano and Tiny checkpoints trained (COCO only, or also an ImageNet-pretrained backbone)? Are there dataset terms that pass through to users of the weights?
4. Can you provide a short written statement of the above that we can keep with our records?

**B. Code provenance (third-party code)**
5. Issue #765 (2021) reported that some functions in `yolox/data/data_augment.py` (`augment_hsv`, `box_candidates`, `random_perspective`) were taken from GPL-3.0-licensed YOLOv5 code. Maintainers replied that the code would be removed and a member said PR #781 fixed it. Can you confirm whether the code currently in the main branch, and in the release or tag that corresponds to the pretrained weights, contains no GPL-3.0-licensed code, and point us to the commit that resolved it?
6. Does the repository contain any other code with a licence different from Apache-2.0 (file headers, vendored code, third-party notices)? Is there a NOTICE file?

**C. Dependencies and tooling**
7. Do the official requirements (`requirements.txt`, `setup.py`) pull in any dependency with a copyleft or non-commercial licence that you are aware of? Is there a recommended list of dependencies with licences?
8. Is the ONNX export path (`tools/export_onnx.py` or equivalent) covered by the same licence, and is there any restriction on running exported models in closed systems?

**D. Contact**
9. Who is the right person or channel for licensing questions, and can we expect a written reply? We will keep your answer private unless you tell us it may be shared.

Thank you for your time.
[Name / role / company]

---
## Internal notes for the reviewers (not part of the message)
- Facts this draft relies on (read 2026-11-30 through a fetch helper): README labels the repo Apache-2.0; the LICENSE file itself could not be read (HTTP 503); issues 1915 and 1865 had **no maintainer reply** on the pages read; issue 765's thread, replies and closure are as summarised above; the README does not say which data the Nano weights were trained on.
- Do not describe YOLOX as licence-clean in any message or document until the counsel checklist (`03-COUNSEL-REVIEW-CHECKLIST-YOLOX.md`) is complete.
- If no answer arrives, the fallback is **not** to use the official weights: train from scratch or pretrain on data whose terms are verified, as counsel approves.
