# Privacy impact assessment and data collection proposal (draft for review)

**DRAFT.** For review and approval by authorised MassMutual stakeholders (data owner, privacy/compliance, information security, legal). **Nothing has been collected, uploaded or processed. No new cheque image may be collected, uploaded or processed until this assessment is approved in writing.** Applicable-law references are for the reviewers to confirm; this is not legal advice.

## 1. Purpose and description of the processing
- **Purpose:** build and independently evaluate a model that **locates fields** (not reads text) on cheque images, plus an independent labelled test set, for the experimental cheque-processing system. Annotation also adds a transcription pass for evaluating OCR engines.
- **Not in scope:** signature capture, detection, annotation or verification; automatic approval, rejection or payment; any use of customer data; any external service.
- **Processing steps:** receive authorised physical material -> (proposed, if approved) fill with fictitious content -> scan/photograph on company devices -> store on-premises -> annotate boxes and attributes -> transcribe test fields -> train/evaluate locally -> retain/delete on schedule.

## 2. Authorised sources only (hard rule)
Material may come **only** from:
1. **Cheque specimens** that the company/bank has explicitly **authorised** for this use (written authorisation on file), or
2. **Physical materials from company test accounts** (company-owned accounts set up for testing; written authorisation on file).
**Excluded, without exception:** any real customer cheque or any document that identifies a real customer or a real private account; cheque images downloaded from the internet or taken from third-party datasets without a recorded licence and approval; **generated or synthetic cheque images** (none may be produced). The existing IDRBT-style dataset and the sealed 30 images are not part of this collection and the sealed 30 stay untouched.

## 3. Proposed content of the cheques (decision required)
| Option | Description | Privacy position |
|---|---|---|
| A | Authorised **blank** specimens/test leaves scanned or photographed as they are (empty fields) | Lowest risk; supplies layouts, absent and empty fields; **no handwriting** so handwriting-field detection is under-supplied |
| B (**needs explicit approval**) | Consenting staff write **fictitious** payee names, amounts and dates by hand on authorised specimens/test leaves | Handwriting is personal data of the writer; mitigations in section 6; supplies handwritten fields |
Rules for B: values are invented (no real person or company as payee; no real account numbers; no real signature: the signature area stays blank or is crossed out, and signatures are never collected); writers use only a pseudonymous id; they may withdraw consent and have their sheets deleted.

## 4. Data inventory
| Data | Personal data? | Notes |
|---|---|---|
| Images of authorised specimens/test leaves (printed bank name, cheque number, IFSC, specimen/test account number) | Not customer data if the source rule holds; confirm the printed account numbers are specimen or company test accounts | Verify before first capture |
| Fictitious handwritten content (option B) | Handwriting style is personal data of the writer | Pseudonymised; no identifying content written |
| Writer record: consent, pseudonymous id, session date | Yes | Stored separately from the images; access restricted |
| Annotation files and transcriptions | Derived from the above; may reproduce fictitious text | Transcriptions never contain personal data by design |
| Annotator and access logs | Yes (staff) | Retained for audit |

## 5. Necessity, proportionality and minimisation
- Collect only what the detector and the independent evaluation need (targets in `YOLO-FIELD-LOCALISATION-INVESTIGATION.md` section 5: a few hundred images across many layouts, scans and photographs); stop when the agreed targets are met.
- No customer data, no real account holders, no real signatures. Minimise the number of writers' details recorded.
- Annotation notes must not contain personal data or value transcriptions (schema rule).

## 6. Risks and mitigations
| Risk | Likelihood / impact | Mitigation |
|---|---|---|
| A real customer's cheque or data enters the set by mistake | Low / high | Source rule and written authorisation per batch; intake checklist; a reviewer verifies printed account numbers against the authorisation list before capture; quarantine and delete on any doubt |
| Printed account numbers on a leaf belong to a private individual | Medium / high | Accept only specimen or company test-account leaves; reject others at intake |
| Handwriting identifies a volunteer | Medium / medium | Consent; pseudonymous id; no signature; no name; limited access; deletion on withdrawal |
| Data leaves the premises (cloud annotation, email, shared drives) | Low / high | On-premises storage and annotation tool; no external transfer; no cloud OCR; endpoint controls; no personal devices |
| Unauthorised access | Medium / high | Role-based access, access logging, encrypted storage, named custodians |
| Annotators see information they should not | Low / medium | Confidentiality undertakings; annotators work only on authorised data |
| Over-retention | Medium / medium | Retention schedule (section 8); deletion verification |
| Dataset reused for unapproved purposes | Low / medium | Purpose limitation recorded; separate approval for any new use; dataset hashes and register |
| Model memorises or leaks content | Low / low | Fictitious values only; models stay internal |

## 7. Security controls
Storage on company on-premises systems with encryption at rest; originals read-only with SHA-256 hashes; annotation tool self-hosted and offline (licence to be reviewed before selection); no upload to external services or models; separate storage for consent records; backups under the same controls; access reviews; incident process and breach notification according to company policy and law.

## 8. Retention and deletion (proposal for approval)
Raw images and annotations: retained for the project's evaluation period [N months, to be set by the data owner], then deleted or archived under approval. Consent records: retained as the law requires. A volunteer's sheets and annotations are deleted on request, with the deletion recorded. Test-set images are retained longest because the independent evaluation must be reproducible; the duration is a decision for the data owner.

## 9. Lawfulness, rights and roles (for reviewers to confirm)
- **Legal basis and consent:** written informed consent for option B; for options A the authorisation of the specimen/test material owner. Whether and how data-protection law applies (for example the Digital Personal Data Protection Act, 2023 in India and any bank-specific policy) is **to be confirmed by counsel/the DPO: unverified here**.
- **Rights:** volunteers can ask what is held, withdraw consent and request deletion.
- **Roles to name:** data owner, DPO or privacy officer, information-security approver, collection coordinator, annotators and adjudicator, custodian of consent records.

## 10. Annex A: data collection proposal
| Item | Proposal (planning targets, to be revised after the annotation pilot) |
|---|---|
| Layout coverage | >= 10 bank/layout families including non-CTS and non-English cheques, only if authorised material exists for them; record bank and layout family |
| Volume | About 600-800 images in total: training, validation and an independent test set with its own layouts and writers |
| Capture | Flatbed scan, multifunction-device scan, CTS scanner if available, and phone photographs (>= 25%) with varied lighting, backgrounds and skew; some degraded captures (>= 15%) |
| Field states | Empty, partial, crossed-out and absent-field cases (>= 10%) using real leaves, not generated images |
| Writers | >= 30 consenting staff, several pens (option B only) |
| Test-set independence | Separate sessions, different writers and annotators from training; layouts held out; hashes frozen; read-only; never used for any decision |
| Annotation | Schema `05-ANNOTATION-SCHEMA.md`; two annotators + adjudicator; 20-image pilot first; offline tool; inter-annotator agreement reported |
| Intake checklist | Written authorisation on file; source type recorded (`SPECIMEN_AUTHORISED` or `TEST_ACCOUNT_AUTHORISED`); account-number check; consent check for option B; pseudonymous id assigned; capture log |

## 11. Approvals required (none obtained)
| Approver | Decision | Date |
|---|---|---|
| Data owner | Approve purpose, sources, retention | |
| Privacy / compliance / DPO | Approve this assessment and option A and/or B | |
| Information security | Approve storage, tool and access model | |
| Legal | Confirm lawful basis, consent text, licence review of tools | |
| Project sponsor | Approve budget and staffing | |
