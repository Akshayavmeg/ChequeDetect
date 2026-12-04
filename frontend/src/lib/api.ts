// Minimal API client for M1. OCR/fraud endpoints from docs/api-design.md land in later milestones.
const API_BASE = import.meta.env.VITE_API_BASE_URL ?? '/api/v1'

export class ApiError extends Error {
  status: number
  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

interface LoginResponse {
  accessToken: string
  expiresIn: number
  role: 'ADMIN' | 'OPERATOR' | 'REVIEWER'
  username: string
}

// UI collects an email (per the login screen spec); the backend's login contract
// (docs/api-design.md §2.1) identifies the user by "username" — the users table
// supports both, so the email value is sent as that field.
export async function login(email: string, password: string): Promise<LoginResponse> {
  const res = await fetch(`${API_BASE}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: email, password }),
  })
  if (!res.ok) {
    const body = await res.json().catch(() => null)
    throw new ApiError(res.status, body?.message ?? 'Invalid email or password.')
  }
  return res.json()
}

export interface HealthStatus {
  status: string
}

export async function checkBackendHealth(): Promise<HealthStatus> {
  const res = await fetch(`${API_BASE.replace(/\/api\/v1$/, '')}/actuator/health`)
  if (!res.ok) throw new ApiError(res.status, 'Backend health check failed.')
  return res.json()
}

// ---- M2: cheque upload ----------------------------------------------------------------------

export interface ChequeRecord {
  chequeId: string
  status: string
  originalFilename: string
  contentType: string
  fileSizeBytes: number
  uploadedBy: string
  uploadedAt: string
}

export interface ChequePage {
  content: ChequeRecord[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

async function errorMessage(res: Response, fallback: string): Promise<string> {
  const body = await res.json().catch(() => null)
  return body?.message ?? fallback
}

export async function listCheques(token: string, page = 0, size = 10): Promise<ChequePage> {
  const res = await fetch(`${API_BASE}/cheques?page=${page}&size=${size}`, {
    headers: { Authorization: `Bearer ${token}` },
  })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load uploaded cheques.'))
  return res.json()
}

// XMLHttpRequest, not fetch: fetch cannot report upload progress.
export function uploadCheque(
  token: string,
  file: File,
  onProgress?: (percent: number) => void,
): Promise<ChequeRecord> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest()
    xhr.open('POST', `${API_BASE}/cheques`)
    xhr.setRequestHeader('Authorization', `Bearer ${token}`)
    xhr.upload.onprogress = (e) => {
      if (e.lengthComputable) onProgress?.(Math.round((e.loaded / e.total) * 100))
    }
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) {
        resolve(JSON.parse(xhr.responseText))
        return
      }
      let message: string | undefined
      try {
        message = JSON.parse(xhr.responseText)?.message
      } catch {
        // nginx's own 413 page is HTML, not our JSON error envelope
      }
      if (!message) {
        message =
          xhr.status === 413
            ? 'The file exceeds the 10 MB limit.'
            : xhr.status === 403
              ? 'You do not have permission to upload cheques.'
              : 'The upload failed. Please try again.'
      }
      reject(new ApiError(xhr.status, message))
    }
    xhr.onerror = () => reject(new ApiError(0, 'Could not reach the server. Check your connection and try again.'))
    const form = new FormData()
    form.append('file', file)
    xhr.send(form)
  })
}

// ---- M4: OCR extraction --------------------------------------------------------------------------
// OCR confidence is a text-recognition score only. It is NOT a fraud probability, and the AI service never approves or rejects.

export type OcrStatus = 'UPLOADED' | 'OCR_PROCESSING' | 'OCR_COMPLETED' | 'OCR_FAILED'
export type FieldStatus = 'DETECTED' | 'NOT_FOUND' | 'UNSUPPORTED'
export type Verification = 'EVALUATED_RULE' | 'PROXY_CONSISTENCY' | 'UNVERIFIED_HEURISTIC'

export interface OcrField {
  value: string | null
  confidence: number | null
  status: FieldStatus
  verification: Verification
}

export const OCR_FIELD_KEYS = [
  'chequeNumber', 'bankName', 'ifsc', 'accountNumber', 'payeeName', 'amountNumeric', 'amountWords', 'chequeDate',
] as const
export type OcrFieldKey = (typeof OCR_FIELD_KEYS)[number]

export interface OcrExtraction {
  engineUsed: string
  pageCount: number
  selectedPage: number
  fields: Record<OcrFieldKey, OcrField>
  ocrConfidence: number | null
  regions: { page: number; text: string; confidence: number; bbox: number[] }[]
  manualReview: { recommended: boolean; reasons: string[] }
  processingMs: number
}

export interface OcrState {
  chequeId: string
  status: OcrStatus
  errorCode: string | null
  retryable: boolean
  processedAt: string | null
  manualReviewRecommended: boolean | null
  result: OcrExtraction | null
}

export async function startOcr(token: string, chequeId: string): Promise<void> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/ocr`, { method: 'POST', headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not start reading this cheque.'))
}

export async function getOcr(token: string, chequeId: string): Promise<OcrState> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/ocr`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the reading result.'))
  return res.json()
}

// ---- M5: operator confirmation and validation -------------------------------------------------------
// Validation results are descriptive. They are not a fraud assessment and not an approval decision.

export type ConfirmFieldName =
  | 'ACCOUNT_NUMBER'
  | 'PAYEE_NAME'
  | 'CHEQUE_DATE'
  | 'EXPECTED_PAYEE'
  | 'AMOUNT'
  | 'AMOUNT_WORDS'
  | 'BANK_NAME'
  | 'CHEQUE_NUMBER'
  | 'IFSC'
  | 'ACCOUNT_HOLDER_NAME'
export type ConfirmAction = 'CONFIRM_AS_READ' | 'CORRECT' | 'MARK_UNREADABLE'
export type ConfirmationStatusName = 'CONFIRMED_AS_READ' | 'CORRECTED' | 'MARKED_UNREADABLE'

export interface ConfirmationFieldState {
  field: ConfirmFieldName
  ocr: { value: string | null; confidence: number | null; status: string; verification: string | null } | null
  current: { version: number; status: ConfirmationStatusName; value: string | null; confirmedBy: string; confirmedAt: string } | null
  suggestion: { maskedAccount: string } | null
}

export interface ConfirmationsResponse {
  chequeId: string
  fields: ConfirmationFieldState[]
}

export async function getConfirmations(token: string, chequeId: string): Promise<ConfirmationsResponse> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/confirmations`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the confirmations.'))
  return res.json()
}

export async function putConfirmation(
  token: string,
  chequeId: string,
  field: ConfirmFieldName,
  body: { action: ConfirmAction; value?: string; expectedVersion: number },
): Promise<ConfirmationFieldState> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/confirmations/${field}`, {
    method: 'PUT',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not save the confirmation.'))
  return res.json()
}

export type RuleName = 'CHEQUE_SERIES' | 'ACCOUNT_STATUS' | 'CHEQUE_DATE' | 'PAYEE_MATCH' | 'DUPLICATE' | 'IFSC_BANK'
export type Outcome = 'PASS' | 'FAIL' | 'INCONCLUSIVE' | 'NOT_APPLICABLE' | 'ERROR'

export interface EvidenceItem {
  input: string
  source: string
  role: 'INPUT' | 'REFERENCE' | 'INFORMATIONAL'
  ocrConfidence: number | null
  reliabilityFlagged: boolean
}

export interface RuleResultView {
  rule: RuleName
  outcome: Outcome
  severity: 'INFO' | 'WARNING' | 'CRITICAL'
  manualReview: boolean
  codes: string[]
  evidence: EvidenceItem[]
  policy: { id: string; status: string } | null
  references: { type: string; id: string; matchedOn: string }[]
  detail: Record<string, unknown> | null
}

export interface ValidationRun {
  chequeId: string
  runNumber: number | null
  status: 'COMPLETED' | 'FAILED' | 'NOT_RUN'
  stale: boolean | null
  overall: string | null
  criticalFailure: boolean | null
  manualReviewRequired: boolean | null
  bankingSource: string | null
  ocrProcessedAt: string | null
  rulesVersion: string | null
  results: RuleResultView[]
}

export async function getValidation(token: string, chequeId: string): Promise<ValidationRun> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/validation`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the validation result.'))
  return res.json()
}

export async function runValidation(token: string, chequeId: string): Promise<ValidationRun> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/validation`, { method: 'POST', headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not run the validation.'))
  return res.json()
}

// ---- M6: fraud analysis (evidence register) -----------------------------------------------------------
// Findings are facts, uncalibrated indicators and inconclusive results. They are not proof of fraud and not a decision.

export type FraudModuleName = 'TAMPERING' | 'DUPLICATE' | 'SIGNATURE' | 'PATTERNS' | 'ANOMALY'
export type FindingTier = 'VERIFIED_FINDING' | 'SUSPICIOUS_INDICATOR' | 'INCONCLUSIVE'
export type ReviewPriority = 'NONE_RAISED' | 'ELEVATED' | 'HIGH'

export interface FraudFinding {
  module: FraudModuleName
  tier: FindingTier
  code: string
  strength: 'WEAK' | 'MODERATE' | 'STRONG' | null
  evidence: { input: string; source: string }[]
  regions: { page: number; bbox: number[] }[]
  references: { type: string; id: string; matchedOn: string }[]
  detail: Record<string, unknown>
}

export interface FraudModuleView {
  module: FraudModuleName
  status: 'COMPLETED' | 'INCONCLUSIVE' | 'NOT_ASSESSED' | 'ERROR'
  reasonCode: string | null
  limitations: string[]
  measurements: Record<string, unknown>
  durationMs: number | null
  version: string | null
}

export interface FraudRun {
  chequeId: string
  runNumber: number | null
  status: 'RUNNING' | 'COMPLETED' | 'FAILED' | 'NOT_RUN'
  errorCode: string | null
  reviewPriority: ReviewPriority | null
  priorityContributions: { module: string; code: string; strength: string; points: number }[] | null
  modules: FraudModuleView[]
  findings: FraudFinding[]
  modulesNotAssessed: { module: string; reason: string }[] | null
  context: { ocrConfidence: number | null; validation: { runNumber: number; overall: string; criticalFailure: boolean; manualReviewRequired: boolean } | null } | null
  stale: boolean | null
  startedAt: string | null
  completedAt: string | null
  notice: string
}

export type ReferralStatus = 'NOT_ANALYSED' | 'IN_PROGRESS' | 'ANALYSED' | 'REFERRED_FOR_REVIEW'

export async function startFraudAnalysis(token: string, chequeId: string): Promise<FraudRun> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/fraud-analysis`, { method: 'POST', headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not start the analysis.'))
  return res.json()
}

export async function getFraudAnalysis(token: string, chequeId: string): Promise<FraudRun> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/fraud-analysis`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the analysis.'))
  return res.json()
}

export async function getFraudReferral(token: string, chequeId: string): Promise<{ chequeId: string; status: ReferralStatus }> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/fraud-referral`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, 'Could not load the referral status.')
  return res.json()
}

/** The original upload as a Blob, fetched with the JWT (the endpoint is authenticated and audited; there is no public URL). */
export async function fetchChequeImage(token: string, chequeId: string): Promise<Blob> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/image`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the cheque image.'))
  return res.blob()
}

// ---- M8: decision recommendation ----------------------------------------------------------------------
// A recommendation for a person, never an action. There is deliberately no score, probability or confidence anywhere in these types.

export type DecisionRecommendation = 'APPROVE' | 'MANUAL_REVIEW' | 'REJECT'
export type DecisionRiskCategory = 'BLOCKED' | 'HIGH_CONCERN' | 'ELEVATED_CONCERN' | 'NOT_ASSESSABLE' | 'NO_CONCERN_IDENTIFIED'
export type DecisionSourceState = 'COMPLETE' | 'MISSING' | 'RUNNING' | 'FAILED' | 'STALE' | 'ERROR' | 'UNRECOGNISED'

export interface DecisionReason {
  code: string
  category: 'HARD_GATE' | 'VERIFIED_FACT' | 'INDICATOR' | 'COVERAGE' | 'DATA_QUALITY' | 'POLICY' | 'INPUT'
  effect: 'FORCES_REJECT' | 'FORCES_REVIEW' | 'RAISES_PRIORITY' | 'INFORMATIONAL' | 'BLOCKS_APPROVAL'
  source: string
  refs: string[]
  codes: string[]
  textKey: string
}

export interface DecisionEvidenceStatus {
  m5: DecisionSourceState
  m5RunId: string | null
  m5Overall: string | null
  fraud: DecisionSourceState
  fraudRunId: string | null
  reviewPriority: string | null
  coverageComplete: boolean
  coverageGaps: string[]
  modules: { module: string; status: string; reasonCode: string | null }[]
}

export interface DecisionView {
  chequeId: string
  runNumber: number | null
  status: 'COMPLETED' | 'FAILED' | 'NOT_RUN'
  recommendation: DecisionRecommendation | null
  riskCategory: DecisionRiskCategory | null
  decidingGate: string | null
  decisionMode: 'RECOMMENDATION_ONLY' | null
  policyVersion: string | null
  engineVersion: string | null
  reasons: DecisionReason[] | null
  evidenceStatus: DecisionEvidenceStatus | null
  limitations: string[] | null
  errorCode: string | null
  stale: boolean | null
  completedAt: string | null
  notice: string
}

export async function computeDecision(token: string, chequeId: string): Promise<DecisionView> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/decision`, { method: 'POST', headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not compute the recommendation.'))
  return res.json()
}

export async function getDecision(token: string, chequeId: string): Promise<DecisionView> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/decision`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the recommendation.'))
  return res.json()
}

// ---- EXPERIMENTAL Dual-OCR comparison (feature-flagged, development only) --------------------------------
// PP-OCRv5 (baseline) and PP-OCRv6 Small (candidate recogniser) read the SAME v5 detections. The two outputs are never merged or ranked: confidence values are
// per-model recognition scores, not comparable and not a measure of correctness. A value only enters the system when an operator picks it.

export type DualOcrSource = 'BASELINE' | 'CANDIDATE' | 'MANUAL'

export interface DualOcrModel {
  recogniser: string
  recogniserSha256: string
  detector: string
  detectorSha256: string
  version: string
  note: string | null
  engineUsed: string
}

export interface DualOcrSide {
  model: DualOcrModel
  extraction: OcrExtraction
}

export interface DualOcrSelection {
  field: ConfirmFieldName
  source: DualOcrSource
  confirmationVersion: number
  selectedBy: string
  selectedAt: string
}

export interface DualOcrRun {
  chequeId: string
  status: 'DISABLED' | 'NOT_RUN' | 'COMPLETED' | 'FAILED'
  runId: string | null
  runNumber: number | null
  architecture: string | null
  startedAt: string | null
  completedAt: string | null
  errorCode: string | null
  baseline: DualOcrSide | null
  candidate: DualOcrSide | null
  sharedDetection: unknown
  selections: DualOcrSelection[]
  notice: string
}

export async function getDualOcrStatus(token: string): Promise<{ enabled: boolean }> {
  const res = await fetch(`${API_BASE}/dual-ocr/status`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, 'Could not check the experimental comparison.')
  return res.json()
}

export async function getDualOcr(token: string, chequeId: string): Promise<DualOcrRun> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/dual-ocr`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the comparison.'))
  return res.json()
}

export async function runDualOcr(token: string, chequeId: string): Promise<DualOcrRun> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/dual-ocr`, { method: 'POST', headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not run the comparison.'))
  return res.json()
}

export async function selectDualOcr(
  token: string,
  chequeId: string,
  body: { runId: string; field: ConfirmFieldName; source: DualOcrSource; value?: string; expectedVersion: number },
): Promise<ConfirmationFieldState> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/dual-ocr/selections`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not save the selected value.'))
  return res.json()
}

// ---- EXPERIMENTAL OCR enhancement (feature-flagged, development only) -------------------------------------
// OpenCV variants, an optional Tesseract printed-field fallback, and anchor-based payee candidates with a transparent ranking. The ranking score orders candidates for a person:
// it is not a probability of being correct and not a fraud score. Raw model confidences are shown per model and are never comparable across models.

export interface EnhanceSupport { model: 'v5' | 'v6'; variant: string; text: string; modelConfidence: number; bbox: number[] }

export interface EnhanceCandidate {
  rank: number
  text: string
  rankingScore: number
  penalty: number
  penalties: string[]
  factors: Record<string, number>
  factorsNotAssessed: string[]
  reasons: string[]
  independentSupports: number
  bbox: number[]
  supports: EnhanceSupport[]
}

export interface EnhanceVariant { name: string; used: boolean; rejected: boolean; rejectReason: string | null; inkRetention: number; skewAngleDeg: number; note: string | null; storedAs: string | null }

export interface EnhanceTesseract {
  engine: 'tesseract'
  invoked: boolean
  reasons: Record<string, string[]>
  skipped?: string
  version?: string
  processingMs?: number
  confidenceScale?: string
  fields?: Record<string, { value: string | null; confidence: number | null; status: string; agreesWith?: string[] }>
  raw?: { psm: number; region: string; tsv: string }[]
}

export interface EnhanceResult {
  architecture: string
  imageSize: { width: number; height: number }
  options: { variants: string[]; tesseract: boolean }
  variants: EnhanceVariant[]
  tesseract: EnhanceTesseract
  payee: {
    decision: 'RANKED' | 'NEEDS_MANUAL_REVIEW'
    reasons: string[]
    candidates: EnhanceCandidate[]
    anchors: { state: string; region: number[]; pay: unknown; bearer: unknown }
    excludedLines: { variant: string; model: string; bbox: number[]; reasons: string[] }[]
    scoring: { weights: Record<string, number>; note: string; formula: string }
    thresholds: Record<string, number>
  }
  processingMs: number
}

export interface EnhanceRun {
  chequeId: string
  status: 'DISABLED' | 'NOT_RUN' | 'RUNNING' | 'COMPLETED' | 'FAILED'
  runId: string | null
  completedAt: string | null
  errorCode: string | null
  result: EnhanceResult | null
  notice: string
}

export async function getEnhanceStatus(token: string): Promise<{ enabled: boolean; preprocessingEnabled: boolean; tesseractEnabled: boolean; variants: string[] }> {
  const res = await fetch(`${API_BASE}/ocr-enhancement/status`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, 'Could not check the experimental enhancement.')
  return res.json()
}

export async function getEnhance(token: string, chequeId: string): Promise<EnhanceRun> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/ocr-enhancement`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the enhancement result.'))
  return res.json()
}

export async function runEnhance(token: string, chequeId: string): Promise<EnhanceRun> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/ocr-enhancement`, { method: 'POST', headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not run the enhancement.'))
  return res.json()
}

export async function selectEnhancePayee(token: string, chequeId: string, body: { runId: string; rank: number; expectedVersion: number }): Promise<ConfirmationFieldState> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/ocr-enhancement/payee-selection`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not save the selected payee.'))
  return res.json()
}

// ---- M9 manual review + field localisation -------------------------------------------------------------------
// A review outcome records the reviewer's assessment only: nothing is approved, rejected or paid. 'Not detected, needs review' is never proof that a field is absent.

export type ReviewStatus = 'PENDING' | 'IN_REVIEW' | 'COMPLETED'
export type ReviewOutcome = 'REVIEWED_NO_CONCERN' | 'CONCERN_RECORDED' | 'ESCALATED' | 'UNRESOLVED_DISPUTED' | 'APPROVED' | 'REJECTED' | 'RETURNED_FOR_CORRECTION'

export interface ReviewCaseSummary {
  caseId: string
  chequeId: string
  chequeFile: string | null
  caseNumber: number
  status: ReviewStatus
  openedReason: string
  openedBy: string
  openedAt: string
  assignedTo: string | null
  assignedAt: string | null
  outcome: ReviewOutcome | null
  completedAt: string | null
  version: number
}

export interface ReviewEvent { type: string; actor: string; at: string; detail: Record<string, unknown> | null }

export interface ReviewFreshness {
  validationFresh: boolean
  validationStatus: string
  validationCriticalFailure: boolean | null
  decisionFresh: boolean | null
  missingConfirmations: string[]
  openDisputes: string[]
  noConcernAllowed: boolean
  blockers: string[]
}

export interface FieldClassState {
  fieldClass: string
  state: 'DETECTED' | 'NOT_DETECTED_NEEDS_REVIEW' | 'FIELD_ABSENT_CONFIRMED'
  detections: number
  bestScore: number | null
  absenceConfirmedBy: string | null
  absenceConfirmedAt: string | null
  absenceNote: string | null
  conflict: boolean
}

export interface FieldDetectionRun {
  chequeId: string
  status: 'DISABLED' | 'NOT_RUN' | 'COMPLETED' | 'FAILED'
  runId: string | null
  errorCode: string | null
  result: { imageSize: { width: number; height: number }; detections: { class: string; score: number; bbox: number[] }[]; model: { name: string } } | null
  states: FieldClassState[]
  notice: string
}

export interface ReviewCaseDetail {
  summary: ReviewCaseSummary
  events: ReviewEvent[]
  freshness: ReviewFreshness
  cheque: { chequeId: string; file: string; contentType: string; uploadedAt: string; status: string } | null
  ocr: { result: OcrExtraction | null; status: string } | null
  dualOcr: { status: string; baseline: { extraction: OcrExtraction } | null; candidate: { extraction: OcrExtraction } | null } | null
  enhancement: { status: string; result: { payee: { decision: string; reasons: string[]; candidates: { rank: number; text: string; rankingScore: number }[] } } | null } | null
  fieldDetection: FieldDetectionRun | null
  confirmations: ConfirmationsResponse | null
  validation: ValidationRun | null
  decision: DecisionView | null
  fraud: FraudRun | null
  sectionErrors: Record<string, string>
  notice: string
}

export interface ReviewSuggestion { chequeId: string; chequeFile: string; uploadedAt: string; reasons: string[] }

async function reviewCall<T>(token: string, path: string, method = 'GET', body?: unknown, fallback = 'The request failed.'): Promise<T> {
  const res = await fetch(`${API_BASE}/manual-review${path}`, {
    method,
    headers: { Authorization: `Bearer ${token}`, ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, fallback))
  return res.json()
}

export const listReviewCases = (token: string, status?: ReviewStatus, mine = false) => reviewCall<ReviewCaseSummary[]>(token, `/cases?${status ? `status=${status}&` : ''}mine=${mine}`, 'GET', undefined, 'Could not load the review queue.')
export const listReviewSuggestions = (token: string) => reviewCall<ReviewSuggestion[]>(token, '/suggested', 'GET', undefined, 'Could not load the suggestions.')
export const getReviewCase = (token: string, caseId: string) => reviewCall<ReviewCaseDetail>(token, `/cases/${caseId}`, 'GET', undefined, 'Could not load the review case.')
export const openReviewCase = (token: string, chequeId: string, reason?: string) => reviewCall<ReviewCaseSummary>(token, `/cheques/${chequeId}/case`, 'POST', reason ? { reason } : undefined, 'Could not open a review case.')
export const claimReviewCase = (token: string, caseId: string) => reviewCall<ReviewCaseSummary>(token, `/cases/${caseId}/claim`, 'POST', undefined, 'Could not claim the case.')
export const releaseReviewCase = (token: string, caseId: string) => reviewCall<ReviewCaseSummary>(token, `/cases/${caseId}/release`, 'POST', undefined, 'Could not release the case.')
export const addReviewNote = (token: string, caseId: string, text: string) => reviewCall<ReviewCaseSummary>(token, `/cases/${caseId}/notes`, 'POST', { text }, 'Could not save the note.')
export const disputeReviewField = (token: string, caseId: string, field: string, reason: string) => reviewCall<ReviewCaseSummary>(token, `/cases/${caseId}/disputes`, 'POST', { field, reason }, 'Could not record the dispute.')
export const resolveReviewDispute = (token: string, caseId: string, field: string, resolution: string) => reviewCall<ReviewCaseSummary>(token, `/cases/${caseId}/disputes/resolve`, 'POST', { field, resolution }, 'Could not resolve the dispute.')
export const completeReviewCase = (token: string, caseId: string, outcome: ReviewOutcome, comment: string, expectedVersion: number) =>
  reviewCall<ReviewCaseSummary>(token, `/cases/${caseId}/complete`, 'POST', { outcome, comment, expectedVersion }, 'Could not record the outcome.')

// ---- field localisation (experimental, flag-gated) -------------------------------------------------
async function fdCall<T>(token: string, path: string, method = 'GET', body?: unknown): Promise<T> {
  const res = await fetch(`${API_BASE}${path}`, { method, headers: { Authorization: `Bearer ${token}`, ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}) }, body: body === undefined ? undefined : JSON.stringify(body) })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'The field detection request failed.'))
  return res.json()
}
export const getFieldDetection = (token: string, chequeId: string) => fdCall<FieldDetectionRun>(token, `/cheques/${chequeId}/field-detection`)
export const runFieldDetection = (token: string, chequeId: string) => fdCall<FieldDetectionRun>(token, `/cheques/${chequeId}/field-detection`, 'POST')
export const confirmFieldAbsence = (token: string, chequeId: string, field: string, note: string) => fdCall<FieldDetectionRun>(token, `/cheques/${chequeId}/field-detection/absence`, 'POST', { field, note })
export const revokeFieldAbsence = (token: string, chequeId: string, field: string) => fdCall<FieldDetectionRun>(token, `/cheques/${chequeId}/field-detection/absence/${field}/revoke`, 'POST')
export const assignReviewCase = (token: string, caseId: string, assignee: string) => reviewCall<ReviewCaseSummary>(token, `/cases/${caseId}/assign`, 'POST', { assignee }, 'Could not assign the case.')

// ---- processing progress (derived from persisted state only) ------------------------------------------
export interface ProgressStage { key: string; label: string; status: 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED' | 'SKIPPED'; errorCode: string | null; retryable: boolean }
export interface ChequeProgress { chequeId: string; percent: number; currentStage: string | null; allDone: boolean; anyFailed: boolean; stages: ProgressStage[] }
export async function getProgress(token: string, chequeId: string): Promise<ChequeProgress> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/progress`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the processing progress.'))
  return res.json()
}

export const getFieldDetectionStatus = (token: string) => fdCall<{ enabled: boolean }>(token, '/field-detection/status')

// ---- reporting, audit, users, settings, search (read-only) ------------------------------------------
async function getJson<T>(token: string, path: string, fallback: string): Promise<T> {
  const res = await fetch(`${API_BASE}${path}`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, res.status === 403 ? 'You do not have access to this information.' : fallback))
  return res.json()
}
export interface OverviewStats {
  totalCheques: number
  byStatus: Record<string, number>
  uploadsPerDay: { day: string; count: number }[]
  days: number
  reviewCasesByStatus: Record<string, number>
  fraudChequesByPriority: Record<string, number> // one per cheque: the priority of its latest completed analysis
  fraudRunsTotal: number
  decisionChequesByRecommendation: Record<string, number>
  avgOcrSeconds: number | null // null when no successful read has a recorded duration
  ocrDurationSamples: number
  timeZone: string // the zone the per-day buckets are cut in
  modulesEnabled: Record<string, boolean>
}
export const getOverviewStats = (token: string, days = 7) => getJson<OverviewStats>(token, `/stats/overview?days=${days}`, 'Could not load the statistics.')
export interface AuditRow { id: string; entityType: string; entityId: string; action: string; actor: string | null; ipAddress: string | null; createdAt: string }
export interface AuditPage { content: AuditRow[]; page: number; size: number; totalElements: number; totalPages: number; actions: string[] }
export const listAuditLogs = (token: string, page: number, action: string, entityType: string) =>
  getJson<AuditPage>(token, `/audit-logs?page=${page}&size=25${action ? `&action=${encodeURIComponent(action)}` : ''}${entityType ? `&entityType=${encodeURIComponent(entityType)}` : ''}`, 'Could not load the audit log.')
export interface UserRow { id: string; username: string; email: string; role: string; active: boolean; createdAt: string }
export const listUsers = (token: string) => getJson<UserRow[]>(token, '/admin/users', 'Could not load the users.')
export interface Setting { group: string; key: string; value: string }
export const getSettings = (token: string) => getJson<Setting[]>(token, '/admin/settings', 'Could not load the settings.')
export interface SearchHit { cheque: ChequeRecord; matchedOn: string }
export const searchCheques = (token: string, q: string) => getJson<SearchHit[]>(token, `/cheques/search?q=${encodeURIComponent(q)}`, 'Search failed.')
export const getCheque = (token: string, id: string) => getJson<ChequeRecord>(token, `/cheques/${id}`, 'Could not load the cheque.')

// ---- Workflow: neutral M6/M7 stage status (every role; no evidence detail) --------------------------------
export type StageState = 'PENDING' | 'PROCESSING' | 'COMPLETED' | 'FAILED' | 'DISABLED' | 'INSUFFICIENT_DATA' | 'NOT_ASSESSED'
export interface AnalysisStages {
  m6: { status: StageState; reason: string | null }
  m7: { status: StageState; reason: string | null }
  autoAfterValidation: boolean
}

export async function getAnalysisStages(token: string, chequeId: string): Promise<AnalysisStages> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/analysis-status`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the analysis status.'))
  return res.json()
}

// ---- Reviewer decision: Approve / Reject through the existing M9 case workflow (open -> claim -> complete) ----------
export type ReviewDecision = 'APPROVED' | 'REJECTED'
export type ChequeReviewState = { kind: 'NONE' } | { kind: 'OPEN'; caseSummary: ReviewCaseSummary } | { kind: 'FINAL'; caseSummary: ReviewCaseSummary }

/** The latest review case of one cheque (the reviewer queue endpoint, filtered; there is no per-cheque lookup endpoint). */
export async function getChequeReviewState(token: string, chequeId: string): Promise<ChequeReviewState> {
  const all = await listReviewCases(token)
  const mine = all.filter((c) => c.chequeId === chequeId).sort((a, b) => b.caseNumber - a.caseNumber)[0]
  return !mine ? { kind: 'NONE' } : mine.status === 'COMPLETED' ? { kind: 'FINAL', caseSummary: mine } : { kind: 'OPEN', caseSummary: mine }
}

/** Records the reviewer's decision on ONE cheque. Every step is an existing endpoint; the server enforces the role, the M9 preconditions and finality. */
export async function decideCheque(token: string, chequeId: string, decision: ReviewDecision, note: string, me: string): Promise<ReviewCaseSummary> {
  let state = await getChequeReviewState(token, chequeId)
  if (state.kind === 'FINAL') throw new ApiError(409, 'This cheque already has a final review decision.')
  let c = state.kind === 'OPEN' ? state.caseSummary : await openReviewCase(token, chequeId)
  if (c.status === 'PENDING') c = await claimReviewCase(token, c.caseId)
  else if (c.assignedTo && c.assignedTo !== me) throw new ApiError(409, `This case is being worked by ${c.assignedTo}.`)
  return completeReviewCase(token, c.caseId, decision, note, c.version)
}

// ---- Eight-field validation (M5): extracted values compared with the reference data that legitimately exists ----------
// Descriptive only: no risk score, no approval or rejection. NOT_AVAILABLE / NOT_APPLICABLE / NOT_ASSESSED mean "could not be evaluated", never a pass.
export type ComparisonResult = 'MATCH' | 'MISMATCH' | 'PARTIAL_MATCH' | 'INCONCLUSIVE' | 'NOT_AVAILABLE' | 'NOT_APPLICABLE' | 'NOT_ASSESSED'
export type ValidationGroup = 'ACCOUNT' | 'CHEQUE_INFO' | 'TRANSACTION' | 'HISTORICAL'
export interface FieldComparisonRow {
  code: string
  group: ValidationGroup
  priority: 'CRITICAL' | 'HIGH'
  field: string
  extracted: string | null
  extractedBasis: string
  reference: string | null
  normalized: string | null
  referenceSource: string
  referenceProvenance: string
  result: ComparisonResult
  explanation: string
  /** How a historical record was matched (EXACT, SAME_CHEQUE_REFERENCE, DUPLICATE_CANDIDATE, ...); null for non-historical rows. */
  matchType: string | null
}
export interface FieldValidationSummary { total: number; assessed: number; match: number; mismatch: number; partialMatch: number; inconclusive: number; unavailable: number }
export interface FieldValidation {
  runId: string
  runNumber: number
  validatedAt: string
  bankingSource: string | null
  reused: boolean
  summary: FieldValidationSummary
  rows: FieldComparisonRow[]
}

/** The latest stored eight-field validation, or null (204) when none has been run yet. */
export async function getFieldValidation(token: string, chequeId: string): Promise<FieldValidation | null> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/field-validation`, { headers: { Authorization: `Bearer ${token}` } })
  if (res.status === 204) return null
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the field validation.'))
  return res.json()
}

export async function runFieldValidation(token: string, chequeId: string): Promise<FieldValidation> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/field-validation`, { method: 'POST', headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not run the field validation.'))
  return res.json()
}

export interface SignatureAnalysis {
  chequeId: string
  analyzedAt: string
  ocrChequeNumber: string | null
  chequeNumberBasis: string
  ocrAccountNumber: string | null
  accountBasis: string
  model: { name: string; version: string | null }
  extraction: { status: 'EXTRACTED' | 'NOT_FOUND'; usable: boolean; warnings: string[]; quality: Record<string, number>; image: string | null }
  reference: { status: 'FOUND' | 'NOT_FOUND' | 'NOT_AVAILABLE' | 'AMBIGUOUS'; chequeNumber: string | null; accountNumber: string | null; count: number; image: string | null; specimen: string | null }
  comparison: { status: 'MATCH' | 'MISMATCH' | 'INCONCLUSIVE' | 'NOT_AVAILABLE'; similarityPercent: number | null; similarity: number | null; thresholds: { match: number; mismatch: number } | null }
  warnings: string[]
  limitations: string[]
}

/** Runs signature extraction + reference lookup + Siamese comparison for one cheque. Nothing is stored or decided. */
export async function runSignatureAnalysis(token: string, chequeId: string): Promise<SignatureAnalysis> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/signature-analysis`, { method: 'POST', headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Signature analysis could not be completed.'))
  return res.json()
}

// ---- funds availability, deletion, assessment reports ---------------------------------------------------------------------
export interface FundsAvailability {
  chequeId: string
  status: 'SUFFICIENT_FUNDS' | 'INSUFFICIENT_FUNDS' | 'NOT_AVAILABLE' | 'INCONCLUSIVE'
  chequeNumber: string | null
  referenceChequeNumber: string | null
  chequeAmount: number | null
  amountBasis: string
  amountLowConfidence: boolean | null
  availableBalance: number | null
  difference: number | null
  shortfall: number | null
  referenceSource: string | null
  balanceImportedAt: string | null
  reasons: string[]
  notice: string
}

/** Cheque amount against the MOCK reference balance of the same cheque number. Read-only; never a fraud signal. */
export async function getFundsAvailability(token: string, chequeId: string): Promise<FundsAvailability> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/funds-availability`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load funds availability.'))
  return res.json()
}

/** Global soft delete by the operator who uploaded the cheque. */
export async function deleteCheque(token: string, chequeId: string, reason?: string): Promise<void> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}`, { method: 'DELETE', headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' }, body: JSON.stringify({ reason: reason?.trim() || null }) })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not delete the cheque.'))
}

export interface ReportSummary { reportId: string; chequeId: string; caseId: string | null; version: number; submittedBy: string; submittedAt: string; operatorComment: string | null }
// eslint-disable-next-line @typescript-eslint/no-explicit-any
export interface AssessmentReportFull { summary: ReportSummary; report: any }

export async function submitAssessmentReport(token: string, chequeId: string, comment?: string): Promise<ReportSummary> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/assessment-reports`, { method: 'POST', headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' }, body: JSON.stringify({ comment: comment?.trim() || null }) })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not submit the report.'))
  return res.json()
}

export async function listAssessmentReports(token: string, chequeId: string): Promise<ReportSummary[]> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/assessment-reports`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the reports.'))
  return res.json()
}

export async function getAssessmentReport(token: string, chequeId: string, version: number): Promise<AssessmentReportFull> {
  const res = await fetch(`${API_BASE}/cheques/${chequeId}/assessment-reports/${version}`, { headers: { Authorization: `Bearer ${token}` } })
  if (!res.ok) throw new ApiError(res.status, await errorMessage(res, 'Could not load the report.'))
  return res.json()
}
