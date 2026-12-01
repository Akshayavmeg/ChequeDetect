import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { EnhancementPanel } from './EnhancementPanel'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getEnhanceStatus: vi.fn(), getEnhance: vi.fn(), runEnhance: vi.fn(), selectEnhancePayee: vi.fn(), getConfirmations: vi.fn() }))
const status = vi.mocked(api.getEnhanceStatus)
const getRun = vi.mocked(api.getEnhance)
const runIt = vi.mocked(api.runEnhance)
const select = vi.mocked(api.selectEnhancePayee)
const getConfs = vi.mocked(api.getConfirmations)

// invented, generic values; the PP-OCRv6 raw confidence is higher on purpose: it must not change anything
const cand = (rank: number, text: string, score: number, over: Partial<api.EnhanceCandidate> = {}): api.EnhanceCandidate => ({
  rank, text, rankingScore: score, penalty: 0, penalties: [], factors: { anchorRelation: 1, modelAgreement: 1 }, factorsNotAssessed: ['variantConsistency'], reasons: ['anchor relation 1.00: anchors both anchors'],
  independentSupports: 2, bbox: [1, 2, 3, 4],
  supports: [{ model: 'v5', variant: 'original', text, modelConfidence: 0.6, bbox: [1, 2, 3, 4] }, { model: 'v6', variant: 'original', text, modelConfidence: 0.97, bbox: [1, 2, 3, 4] }], ...over,
})
const result = (over: Partial<api.EnhanceResult['payee']> = {}, tess: Partial<api.EnhanceTesseract> = {}): api.EnhanceResult => ({
  architecture: 'ENHANCEMENT_V1', imageSize: { width: 600, height: 200 }, options: { variants: ['original'], tesseract: false }, processingMs: 5,
  variants: [{ name: 'original', used: true, rejected: false, rejectReason: null, inkRetention: 1, skewAngleDeg: 0, note: null, storedAs: null },
    { name: 'adaptive', used: false, rejected: true, rejectReason: 'STROKE_LOSS_RISK', inkRetention: 0.3, skewAngleDeg: 0, note: null, storedAs: null }],
  tesseract: { engine: 'tesseract', invoked: false, reasons: {}, skipped: 'DISABLED_BY_REQUEST', ...tess },
  payee: { decision: 'RANKED', reasons: [], candidates: [cand(1, 'Candidate One', 0.81), cand(2, 'Candidate Two', 0.55)], anchors: { state: 'BOTH_ANCHORS', region: [1, 2, 3, 4], pay: null, bearer: null },
    excludedLines: [], scoring: { weights: {}, note: 'not a probability', formula: 'f' }, thresholds: {}, ...over },
})
const done = (res = result(), runId = 'run-1'): api.EnhanceRun => ({ chequeId: 'c1', status: 'COMPLETED', runId, completedAt: '2026-11-30T10:00:00Z', errorCode: null, result: res, notice: 'n' })
const empty = (s: api.EnhanceRun['status'], extra: Partial<api.EnhanceRun> = {}): api.EnhanceRun => ({ chequeId: 'c1', status: s, runId: null, completedAt: null, errorCode: null, result: null, notice: 'n', ...extra })
const confs = (): api.ConfirmationsResponse => ({ chequeId: 'c1', fields: [{ field: 'PAYEE_NAME', ocr: null, current: { version: 3, status: 'CORRECTED', value: 'x', confirmedBy: 'op', confirmedAt: '' }, suggestion: null }] })

const renderIt = (canWrite = true, onChanged = vi.fn(), pollMs = 5) => render(<EnhancementPanel chequeId="c1" token="t" canWrite={canWrite} onChanged={onChanged} pollMs={pollMs} />)

beforeEach(() => {
  vi.clearAllMocks()
  status.mockResolvedValue({ enabled: true, preprocessingEnabled: false, tesseractEnabled: false, variants: ['original'] })
  getRun.mockResolvedValue(done())
  getConfs.mockResolvedValue(confs())
})

describe('EnhancementPanel', () => {
  it('renders nothing and loads nothing while the feature flag is off, or when it cannot be read', async () => {
    status.mockResolvedValue({ enabled: false, preprocessingEnabled: false, tesseractEnabled: false, variants: [] })
    const a = renderIt()
    await waitFor(() => expect(status).toHaveBeenCalled())
    expect(a.container).toBeEmptyDOMElement()
    expect(getRun).not.toHaveBeenCalled()
    a.unmount()
    status.mockRejectedValue(new Error('down'))
    const b = renderIt()
    await waitFor(() => expect(status).toHaveBeenCalledTimes(2))
    expect(b.container).toBeEmptyDOMElement()
  })

  it('shows ranked candidates in rank order with the score explicitly not a probability and nothing pre-selected', async () => {
    renderIt()
    expect(await screen.findByText('Experimental payee candidates')).toBeInTheDocument()
    const items = screen.getAllByRole('listitem').filter((li) => li.hasAttribute('data-rank'))
    expect(items.map((li) => li.getAttribute('data-rank'))).toEqual(['1', '2'])
    expect(within(items[0]).getByText('Candidate One')).toBeInTheDocument()
    expect(within(items[0]).getByText(/Ranking score 0\.81 \(not a probability\)/)).toBeInTheDocument()
    expect(select).not.toHaveBeenCalled()
    expect(screen.queryByText(/recommended|best match|confirmed|approved/i)).not.toBeInTheDocument()
  })

  it("explains every ranking: factors, what was not assessed, penalties and each model's own raw reading", async () => {
    getRun.mockResolvedValue(done(result({ candidates: [cand(1, 'Candidate One', 0.4, { penalty: 0.3, penalties: ['printed-text contamination: 2 printed cheque word(s) in the text'] })] })))
    renderIt()
    await screen.findByText('Candidate One')
    expect(screen.getByText(/Position relative to the Pay \/ Bearer labels/)).toBeInTheDocument()
    expect(screen.getByText(/Not assessed: Same text across image variants/)).toBeInTheDocument()
    expect(screen.getByText(/Penalties \(−0\.30\): printed-text contamination/)).toBeInTheDocument()
    expect(screen.getByText(/PP-OCRv5 · original: “Candidate One” \(60% by this model\)/)).toBeInTheDocument()
    expect(screen.getByText(/PP-OCRv6 Small · original: “Candidate One” \(97% by this model\)/)).toBeInTheDocument()
    expect(screen.getByText(/each model's confidence is on its own scale/)).toBeInTheDocument()
  })

  it('shows NEEDS_MANUAL_REVIEW with the plain-language reasons', async () => {
    getRun.mockResolvedValue(done(result({ decision: 'NEEDS_MANUAL_REVIEW', reasons: ['AMBIGUOUS_TOP_CANDIDATES', 'NO_ANCHOR_FOUND'], anchors: { state: 'NONE', region: [0, 0, 1, 1], pay: null, bearer: null } })))
    renderIt()
    expect(await screen.findByText('Needs manual review')).toBeInTheDocument()
    expect(screen.getByText(/about equally supported/)).toBeInTheDocument()
    expect(screen.getByText(/No printed "Pay" \/ "or Bearer" label was found/)).toBeInTheDocument()
    expect(screen.getByText(/No label was found; a general body area was searched/)).toBeInTheDocument()
  })

  it('handles an empty candidate list', async () => {
    getRun.mockResolvedValue(done(result({ decision: 'NEEDS_MANUAL_REVIEW', reasons: ['NO_CANDIDATES'], candidates: [] })))
    renderIt()
    expect(await screen.findByText(/No candidate to show/)).toBeInTheDocument()
  })

  it('saves a candidate only when the operator presses its button, with the current payee version', async () => {
    const onChanged = vi.fn()
    select.mockResolvedValue({} as api.ConfirmationFieldState)
    renderIt(true, onChanged)
    await screen.findByText('Candidate Two')
    await userEvent.click(screen.getByRole('button', { name: 'Use candidate 2 as payee' }))
    await waitFor(() => expect(select).toHaveBeenCalledWith('t', 'c1', { runId: 'run-1', rank: 2, expectedVersion: 3 }))
    expect(onChanged).toHaveBeenCalled()
  })

  it('offers no buttons to a view-only user', async () => {
    renderIt(false)
    await screen.findByText('Candidate One')
    expect(screen.queryByRole('button', { name: /Use candidate/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Run enhancement/ })).not.toBeInTheDocument()
  })

  it('reloads and explains when the payee was changed by someone else', async () => {
    select.mockRejectedValue(new api.ApiError(409, 'This field was changed by someone else.'))
    renderIt()
    await screen.findByText('Candidate One')
    await userEvent.click(screen.getByRole('button', { name: 'Use candidate 1 as payee' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('changed by someone else')
    expect(getRun).toHaveBeenCalledTimes(2)
  })

  it('lists the image variants (and flags a rejected one) and says the original is never changed', async () => {
    renderIt()
    await screen.findByText('Candidate One')
    expect(screen.getByText(/Image variants used \(1 of 2\)/)).toBeInTheDocument()
    expect(screen.getByText(/excluded: possible loss of handwriting strokes/)).toBeInTheDocument()
    expect(screen.getByText(/original cheque image is never changed/)).toBeInTheDocument()
  })

  it('shows Tesseract as not used, with the reason, when it did not run', async () => {
    renderIt()
    await screen.findByText('Candidate One')
    expect(screen.getByText(/Tesseract printed-field fallback \(not used\)/)).toBeInTheDocument()
    expect(screen.getByText(/Not used: DISABLED_BY_REQUEST/)).toBeInTheDocument()
  })

  it('shows what Tesseract read, why it ran, and that it is not merged or assumed better', async () => {
    getRun.mockResolvedValue(done(result({}, { invoked: true, skipped: undefined, version: 'tesseract 5.3.0', confidenceScale: 'Own scale.', reasons: { ifsc: ['NOT_FOUND_BY_BOTH_MODELS'] }, fields: { ifsc: { value: 'UTIB0001234', confidence: 0.91, status: 'DETECTED', agreesWith: [] } } })))
    renderIt()
    await screen.findByText('Candidate One')
    expect(screen.getByText(/Tesseract printed-field fallback \(ran\)/)).toBeInTheDocument()
    expect(screen.getByText(/ifsc: UTIB0001234 \(91% by Tesseract\) · triggered by NOT_FOUND_BY_BOTH_MODELS/)).toBeInTheDocument()
    expect(screen.getByText(/not merged with either PaddleOCR model, and is not assumed to be better/)).toBeInTheDocument()
  })

  it('runs on request, and a timed-out request waits for the stored result instead of failing', async () => {
    getRun.mockResolvedValueOnce(empty('NOT_RUN'))
    renderIt()
    expect(await screen.findByText(/has not been run for this cheque yet/)).toBeInTheDocument()
    runIt.mockRejectedValue(new api.ApiError(504, 'Gateway Time-out'))
    getRun.mockResolvedValueOnce(empty('RUNNING')).mockResolvedValue(done())
    await userEvent.click(screen.getByRole('button', { name: 'Run enhancement' }))
    expect(await screen.findByText('Candidate One', {}, { timeout: 3000 })).toBeInTheDocument()
    expect(runIt).toHaveBeenCalledWith('t', 'c1')
  })

  it('shows a failed run clearly', async () => {
    getRun.mockResolvedValue(empty('FAILED', { errorCode: 'ENHANCE_SERVICE_UNAVAILABLE' }))
    renderIt()
    expect(await screen.findByText(/last enhancement run failed \(ENHANCE_SERVICE_UNAVAILABLE\)/)).toBeInTheDocument()
  })
})
