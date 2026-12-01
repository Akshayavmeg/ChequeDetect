# Ultralytics Enterprise: quote-request draft and Order Form checklist

**DRAFT. NOT SENT. NOT SIGNED.** Prepared for review by authorised MassMutual stakeholders and counsel. No licence is to be purchased, signed or accepted from this document. Items in [BRACKETS] are placeholders to be filled by the sender. Do not send any cheque image, dataset or personal data with this request.

---
## Part A: quote-request letter (draft)
**To:** Ultralytics, Sales / Enterprise licensing
**From:** [Authorised MassMutual contact: name, role, company, email]
**Date:** [date]
**Subject:** Enterprise licence enquiry for an internal, on-premises document-field detection system

Dear Ultralytics team,

[COMPANY] is evaluating Ultralytics YOLO for **localising fields on bank-cheque images inside an internal, on-premises processing system**. We would like a written quote and a draft Order Form, and written answers to the questions below, before we make any decision. This is an enquiry only; it is not an offer to purchase.

**1. Intended use**
- A small object-detection model (nano size, possibly one size larger) that finds eight field regions on a cheque image. It does not read text.
- Training: we would train on our **own** data (privacy-approved cheque specimens and test-account materials) on our own hardware, CPU-only, without sending data to any third party.
- Deployment: an **internal, on-premises** service (development, test and later possibly production environments), running on CPU, offline. The model would be exported (for example to ONNX) and run inside our own service. We do not distribute the software or the models to customers, branches or any third party.
- Not a SaaS or API offering to others. Estimated scale: [number of users / instances / environments / business units].

**2. What we need from you**
1. A written quote with the fee structure (base fee, any internal-use or production fee) and the term, renewal and price-increase terms.
2. A draft Order Form listing the exact models covered (we propose: [nano-size model name and version] and [one size larger] for fallback).
3. Written confirmation of the points in the checklist in Part B, in particular the position on **exported-model deployment without the Ultralytics package**, the **licence of the official pretrained checkpoints**, and **what happens to models we trained during the term if the licence ends**.
4. Your standard Enterprise Software Licence (and any addenda) in full, for review by our counsel.
5. Confirmation of what network connections the software makes (telemetry, update checks, model downloads) and how to run it fully offline.

**3. Boundaries**
We will not share cheque images or personal data with you. We have not accepted any licence terms. Our decision depends on the answers and on internal approvals.

Please reply to [contact]. Thank you.
[Name / role / company]

---
## Part B: Order Form requirements checklist (status column to be completed by reviewers)
Source of the items: terms observed in Ultralytics' published Enterprise Software Licence and licensing pages (read 2026-11-30; some sections were read only in summary): **items marked "published" must be re-verified from the original documents**.

| # | Requirement | Why it matters | Published position (to verify) | Required in the Order Form | Status |
|---|---|---|---|---|---|
| 1 | **Models covered** named exactly (name, version, sizes) | Only models listed in the Order Form are covered; future models are not automatic | "Only models listed in the Order Form"; "Future YOLO Models are not automatically included" | List nano + one size up; add a right to add newer releases at no extra fee or at a stated fee | open |
| 2 | **Pretrained checkpoints**: which official weights may we start from, and under what licence | The licence of a specific checkpoint (for example a nano `.pt` file) is not stated on any page read | Not stated | An explicit list of covered checkpoints and their terms, including the dataset on which they were trained | open |
| 3 | **Training scope** | Models we train with the software on our own data | Licensee owns custom-trained models (excluding the underlying software and models) | Confirmation of ownership; training on-premises on CPU/GPU; unlimited internal training runs | open |
| 4 | **Post-term rights** for models we trained during the term | After the term, use "shall be subject to the terms and conditions of the AGPL 3.0 license" | Falls back to AGPL-3.0 | Written statement that models trained during the term remain usable internally after the term without obligations, or a defined transition period and price | open (high risk) |
| 5 | **Deployment of exported models** (ONNX or other) run without the Ultralytics package | Not addressed on any page read | Not stated | Explicit permission to deploy exported models in our own internal services | open (blocking) |
| 6 | **Deployment scope**: internal, on-premises, environments (dev/test/prod), instances, users, business units | License scope is defined by number of users/instances/business units | "License Scope"; internal operations count as production | Scope written to cover all environments and growth within [N] instances | open |
| 7 | **Fee structure**: base fee, internal-use/production fee, any per-instance fee | Cost certainty | Annual base fee + production licence; amounts not published; fees non-refundable | Full price schedule; price protection | open |
| 8 | **Term and renewal** | Not perpetual; auto-renews yearly | Initial Term on Order Form; renewal increase up to 5% | Initial term [N] years; renewal cap; notice period; right not to renew | open |
| 9 | **Termination and exit** | Lock-in and continuity | Commercial licence does not survive termination (summary) | Transition rights; no obligation to publish our source on lapse; data/model export | open |
| 10 | **Redistribution / affiliates** | No distribution or sublicensing to third parties; licence only to the Licensee | "may not distribute, sublicense"; "only granted to Licensee" | Affiliates and contractors who work for us may use it internally; confirm what counts as "third party" | open |
| 11 | **Source and open-source copyleft exemption** | The exemption from copyleft exists "solely during the Term" | As published | State that our internal application is not a derivative work that must be published | open (counsel) |
| 12 | **Third-party datasets and components** | Ultralytics grants no rights in third-party datasets; any pretraining data terms are the licensee's responsibility | ToS: no rights to Third-Party Datasets | Disclosure of third-party components/licences in the software and checkpoints | open |
| 13 | **Telemetry and offline operation** | Cheque data must stay local; no outbound connections | Not stated in what was read | Written confirmation that the software runs fully offline and a list of any network calls and how to disable them | open (blocking) |
| 14 | **IP indemnity** | Protection against third-party IP claims | Not stated in what was read | Indemnity clause | open |
| 15 | **Support and updates** | Security patches, versions | Not stated in what was read | Support level, update policy, security-fix SLA | open |
| 16 | **Audit rights** | Compliance verification burden | Not stated in what was read | Audit scope, notice, confidentiality | open |
| 17 | **Confidentiality** | The Order Form terms are confidential information | Commercial terms treated as confidential | Mutual NDA; our right to share terms with counsel/auditors | open |
| 18 | **Data protection** | No personal data is to be exchanged | n/a | A clause that no personal data or cheque images are provided to the vendor | open |
| 19 | **Governing law, dispute resolution, assignment, change of control, export control** | Standard legal terms | Not summarised | Counsel review | open |
| 20 | **Definition of "SaaS" and "value-driving element"** | Terms restrict using the software as the primary value of a product | "not a software-as-a-service offering"; "primary or material value-driving element" | Confirm our internal cheque-processing application is outside these restrictions | open (counsel) |

## Part C: approvals required before any signature (none obtained)
- Counsel review of the full Enterprise Software Licence and the draft Order Form.
- Finance approval of the fee and the multi-year commitment.
- Information-security approval of the offline/telemetry position.
- Business owner approval of the dependency and exit plan (the fallback is AGPL-3.0 after the term; the alternative detector is YOLOX-Nano pending its own reviews).
- **No purchase, signature or acceptance is authorised by this draft.**
