import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { FraudEvidencePanel } from './FraudEvidencePanel'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getFraudAnalysis: vi.fn(), startFraudAnalysis: vi.fn(), fetchChequeImage: vi.fn() }))
const getRun = vi.mocked(api.getFraudAnalysis)
const startRun = vi.mocked(api.startFraudAnalysis)
const fetchImage = vi.mocked(api.fetchChequeImage)

// invented, generic values only
const NOTICE = 'Indicators are not proof of fraud and are not a decision. A person must review the evidence.'
const mod = (module: api.FraudModuleName, status: api.FraudModuleView['status'], reasonCode: string | null = null, limitations: string[] = []): api.FraudModuleView =>
  ({ module, status, reasonCode, limitations, measurements: {}, durationMs: 5, version: 'x' })
const finding = (over: Partial<api.FraudFinding>): api.FraudFinding => ({
  module: 'PATTERNS', tier: 'SUSPICIOUS_INDICATOR', code: 'ACCOUNT_BURST', strength: 'MODERATE', evidence: [], regions: [], references: [], detail: { comparedWith: 'other cheques of the same account' }, ...over,
})
const run = (over: Partial<api.FraudRun> = {}): api.FraudRun => ({
  chequeId: 'c1', runNumber: 1, status: 'COMPLETED', errorCode: null, reviewPriority: 'NONE_RAISED', priorityContributions: [], modules: [
    mod('TAMPERING', 'NOT_ASSESSED', 'MODULE_DISABLED'), mod('DUPLICATE', 'NOT_ASSESSED', 'MODULE_DISABLED'), mod('SIGNATURE', 'NOT_ASSESSED', 'MODULE_DISABLED'), mod('PATTERNS', 'NOT_ASSESSED', 'MODULE_DISABLED'), mod('ANOMALY', 'NOT_ASSESSED', 'MODULE_DISABLED'),
  ], findings: [], modulesNotAssessed: [], context: { ocrConfidence: 0.91, validation: { runNumber: 2, overall: 'NEEDS_REVIEW', criticalFailure: false, manualReviewRequired: true } },
  stale: false, startedAt: null, completedAt: null, notice: NOTICE, ...over,
})
const NOT_RUN = run({ runNumber: null, status: 'NOT_RUN', reviewPriority: null, modules: [], context: null, stale: null })
const renderIt = (canRun = true) => render(<FraudEvidencePanel chequeId="c1" token="t" canRun={canRun} />)

beforeEach(() => {
  vi.clearAllMocks()
  getRun.mockResolvedValue(NOT_RUN)
})

describe('FraudEvidencePanel', () => {
  it('always shows the "not proof, not a decision" notice and offers to run', async () => {
    renderIt()
    expect(await screen.findByText(/No analysis has been run/)).toBeInTheDocument()
    expect(screen.getByText(/not proof of fraud and are not a decision/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Run analysis' })).toBeInTheDocument()
  })

  it('starts an analysis and polls until it finishes', async () => {
    startRun.mockResolvedValue(run({ status: 'RUNNING', reviewPriority: null, modules: [], context: null }))
    getRun.mockResolvedValueOnce(NOT_RUN).mockResolvedValue(run())
    renderIt()
    await userEvent.click(await screen.findByRole('button', { name: 'Run analysis' }))
    expect(startRun).toHaveBeenCalledWith('t', 'c1')
    expect(await screen.findByText(/Analysing/)).toBeInTheDocument()
    expect(await screen.findByText('No indicators raised', {}, { timeout: 4000 })).toBeInTheDocument()
  })

  it('shows disabled modules as not assessed, never as clear', async () => {
    getRun.mockResolvedValue(run({ modulesNotAssessed: [{ module: 'TAMPERING', reason: 'MODULE_DISABLED' }] }))
    renderIt()
    expect(await screen.findAllByText('Not assessed')).toHaveLength(5)
    expect(screen.getAllByText('Amount and transaction anomalies').length).toBeGreaterThan(0) // listed in the table and explained in its own section, switched off, never "clear"
    expect(screen.getByText(/Anomaly analysis is switched off in this installation/)).toBeInTheDocument()
    expect(screen.getAllByText('This module is switched off.').length).toBeGreaterThan(0)
    expect(screen.queryByText(/clear|authentic|genuine/i)).not.toBeInTheDocument()
  })

  it('keeps verified facts, indicators and inconclusive results in separate groups', async () => {
    getRun.mockResolvedValue(run({
      reviewPriority: 'ELEVATED',
      priorityContributions: [{ module: 'PATTERNS', code: 'ACCOUNT_BURST', strength: 'MODERATE', points: 2 }],
      modules: [mod('DUPLICATE', 'COMPLETED'), mod('PATTERNS', 'COMPLETED'), mod('SIGNATURE', 'INCONCLUSIVE', 'SIGNATURE_COMPARISON_NOT_PERFORMED', ['NO_SIGNATURE_COMPARISON_IN_THIS_RELEASE'])],
      findings: [
        finding({ module: 'DUPLICATE', tier: 'VERIFIED_FINDING', code: 'M5_DUPLICATE_FILE_SHA256', strength: null, references: [{ type: 'CHEQUE', id: '11111111-1111-1111-1111-111111111111', matchedOn: 'FILE_SHA256' }], detail: {} }),
        finding({}),
        finding({ module: 'SIGNATURE', tier: 'INCONCLUSIVE', code: 'SIGNATURE_COMPARISON_NOT_PERFORMED', strength: null, detail: {} }),
      ],
    }))
    renderIt()
    const facts = await screen.findByLabelText('Verified facts')
    const indicators = screen.getByLabelText('Suspicious indicators')
    const inconclusive = screen.getByLabelText('Inconclusive')
    expect(within(facts).getByText(/same file was uploaded for another cheque/)).toBeInTheDocument()
    expect(within(facts).getByText('11111111-1111-1111-1111-111111111111')).toBeInTheDocument()
    expect(within(facts).getByText(/not a conclusion that fraud occurred/)).toBeInTheDocument()
    expect(within(indicators).getByText(/Many other cheques of the same confirmed account/)).toBeInTheDocument()
    expect(within(indicators).getByText('Moderate (uncalibrated)')).toBeInTheDocument()
    expect(within(indicators).getByText(/Compared with: other cheques of the same account/)).toBeInTheDocument()
    expect(within(inconclusive).getByText(/Signatures are not compared in this release/)).toBeInTheDocument()
    expect(screen.getByText('Elevated review priority')).toBeInTheDocument()
    expect(screen.getByText(/not a probability of fraud, not a score and not a decision/)).toBeInTheDocument()
  })

  it.each([['NONE_RAISED', 'No indicators raised'], ['ELEVATED', 'Elevated review priority'], ['HIGH', 'High review priority']] as const)('labels the %s band as a priority, never a verdict', async (band, label) => {
    getRun.mockResolvedValue(run({ reviewPriority: band }))
    renderIt()
    expect(await screen.findByText(label)).toBeInTheDocument()
    expect(screen.queryByText(/rejected|approved|fraudulent|forged|tampered/i)).not.toBeInTheDocument()
  })

  it('shows reading confidence and validation beside the findings, not merged', async () => {
    getRun.mockResolvedValue(run())
    renderIt()
    expect(await screen.findByText(/not combined with them/)).toBeInTheDocument()
    expect(screen.getByText(/Reading confidence: 91%/)).toBeInTheDocument()
    expect(screen.getByText(/Validation: run 2, needs review/)).toBeInTheDocument()
  })

  it('draws the region of a finding over the original image fetched with the token', async () => {
    URL.createObjectURL = vi.fn(() => 'blob:fake')
    URL.revokeObjectURL = vi.fn()
    fetchImage.mockResolvedValue(new Blob([new Uint8Array([1])], { type: 'image/png' }))
    getRun.mockResolvedValue(run({
      modules: [mod('TAMPERING', 'COMPLETED')],
      findings: [finding({ module: 'TAMPERING', code: 'NOISE_LEVEL_INCONSISTENCY', strength: 'WEAK', regions: [{ page: 1, bbox: [10, 20, 110, 220] }], detail: { comparedWith: 'flat background blocks of the same page' } })],
    }))
    renderIt()
    await userEvent.click(await screen.findByRole('button', { name: 'Show region on the cheque' }))
    expect(fetchImage).toHaveBeenCalledWith('t', 'c1')
    const img = await screen.findByAltText('Cheque with the selected region outlined')
    Object.defineProperty(img, 'naturalWidth', { value: 1000 })
    Object.defineProperty(img, 'naturalHeight', { value: 500 })
    img.dispatchEvent(new Event('load'))
    const box = await screen.findByTestId('region-box')
    expect(box.getAttribute('width')).toBe('100')
    expect(box.getAttribute('height')).toBe('200')
    expect(screen.getByText('Weak (uncalibrated)')).toBeInTheDocument()
  })

  it('explains that overlays are unavailable for PDFs', async () => {
    fetchImage.mockResolvedValue(new Blob([new Uint8Array([1])], { type: 'application/pdf' }))
    getRun.mockResolvedValue(run({ findings: [finding({ module: 'TAMPERING', code: 'NOISE_LEVEL_INCONSISTENCY', strength: 'WEAK', regions: [{ page: 1, bbox: [1, 2, 3, 4] }] })] }))
    renderIt()
    await userEvent.click(await screen.findByRole('button', { name: 'Show region on the cheque' }))
    expect(await screen.findByText(/not available for PDF files/)).toBeInTheDocument()
  })

  it('warns when inputs changed and when a run failed', async () => {
    getRun.mockResolvedValue(run({ stale: true }))
    const { unmount } = renderIt()
    expect(await screen.findByText(/Inputs changed since this analysis/)).toBeInTheDocument()
    unmount()
    getRun.mockResolvedValue(run({ status: 'FAILED', errorCode: 'FRAUD_ANALYSIS_ERROR', reviewPriority: null, modules: [] }))
    renderIt()
    expect(await screen.findByText(/did not finish/)).toBeInTheDocument()
  })

  it('has no run button without permission, and shows load and start errors', async () => {
    getRun.mockResolvedValue(NOT_RUN)
    const { unmount } = renderIt(false)
    await screen.findByText(/No analysis has been run/)
    expect(screen.queryByRole('button', { name: 'Run analysis' })).not.toBeInTheDocument()
    unmount()
    getRun.mockRejectedValue(new api.ApiError(403, 'You do not have permission to perform this action.'))
    renderIt()
    expect(await screen.findByRole('alert')).toHaveTextContent('permission')
    startRun.mockRejectedValue(new api.ApiError(409, 'A fraud analysis is already running for this cheque.'))
    await userEvent.click(screen.getByRole('button', { name: 'Run analysis' }))
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('already running'))
  })

  it('shows anomaly indicators in plain language, labelled as weak signals and never as a conclusion', async () => {
    getRun.mockResolvedValue(run({
      reviewPriority: 'ELEVATED',
      modules: [mod('ANOMALY', 'COMPLETED')],
      findings: [
        finding({ module: 'ANOMALY', code: 'AMOUNT_HIGH_FOR_ACCOUNT', strength: 'MODERATE', detail: { comparedWith: 'this account’s earlier operator-confirmed amounts (12 eligible records)', robustDeviation: 6.7 } }),
        finding({ module: 'ANOMALY', code: 'NEW_PAYEE_FOR_ACCOUNT', strength: 'WEAK', detail: { comparedWith: 'payees on this account’s earlier confirmed cheques' } }),
        finding({ module: 'ANOMALY', tier: 'INCONCLUSIVE', strength: null, code: 'INSUFFICIENT_DATE_HISTORY', detail: {} }),
      ],
    }))
    renderIt()
    expect(await screen.findByText(/unusually high compared with this account/)).toBeInTheDocument()
    expect(screen.getByText(/common and legitimate \(weak signal\)/)).toBeInTheDocument()
    expect(screen.getByText(/Not enough earlier confirmed cheque dates/)).toBeInTheDocument()
    expect(screen.queryByText(/fraud(ulent)? (detected|confirmed)|forged|tampered/i)).not.toBeInTheDocument()
  })

  it('shows the anomaly section inside the panel, keeps its findings under their tier, and labels compared records as earlier records', async () => {
    const m = { ...mod('ANOMALY', 'COMPLETED'), measurements: { baselinePolicy: { policy: 'anomaly.eligibility.1' }, A1: { detector: 'A1', assessed: true, result: 'UNUSUAL', amount: '5000.00', historyMedian: 1000, historyLowest: 980, historyHighest: 1020, robustDeviation: 26.9, historyCount: 12 },
      A2: { detector: 'A2', assessed: false, result: 'INCONCLUSIVE', reason: 'INSUFFICIENT_RECENT_AMOUNTS', historyCount: 3, requiredRecentRecords: 5 } } }
    getRun.mockResolvedValue(run({
      reviewPriority: 'ELEVATED', modules: [m],
      findings: [finding({ module: 'ANOMALY', code: 'AMOUNT_HIGH_FOR_ACCOUNT', strength: 'MODERATE', references: [{ type: 'CHEQUE', id: 'rec-1', matchedOn: 'BASELINE_RECORD' }], detail: { comparedWith: 'this account’s earlier operator-confirmed amounts (12 eligible records)' } })],
    }))
    renderIt()
    expect(await screen.findByRole('region', { name: 'Amount and transaction anomalies' })).toBeInTheDocument()
    expect(screen.getByText('Unusual: moderate indicator')).toBeInTheDocument()
    expect(screen.getByText(/Earlier record compared/)).toBeInTheDocument()
    expect(screen.queryByText(/Matching cheque record/)).not.toBeInTheDocument()
    expect(within(screen.getByLabelText('Suspicious indicators')).getByText(/unusually high compared with this account/)).toBeInTheDocument()   // the finding itself stays in its tier
  })
})
