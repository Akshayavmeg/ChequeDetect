import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { DualOcrPanel } from './DualOcrPanel'

vi.mock('./ChequeImageViewer', () => ({
  LABELS: { chequeNumber: 'Cheque number', bankName: 'Bank', ifsc: 'IFSC', accountNumber: 'Account number', payeeName: 'Payee', amountNumeric: 'Amount (figures)', amountWords: 'Amount (words)', chequeDate: 'Cheque date' },
  ChequeImageViewer: ({ result }: { result: api.OcrExtraction }) => <div data-testid="viewer">regions: {result.regions.length}</div>,
}))
vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getDualOcrStatus: vi.fn(), getDualOcr: vi.fn(), runDualOcr: vi.fn(), selectDualOcr: vi.fn(), getConfirmations: vi.fn() }))
const status = vi.mocked(api.getDualOcrStatus)
const getRun = vi.mocked(api.getDualOcr)
const runIt = vi.mocked(api.runDualOcr)
const select = vi.mocked(api.selectDualOcr)
const getConfs = vi.mocked(api.getConfirmations)

// invented, generic values. The candidate has the HIGHER confidence on purpose: the panel must not prefer it.
const f = (value: string | null, confidence: number | null): api.OcrField => ({ value, confidence: value ? confidence : null, status: value ? 'DETECTED' : 'NOT_FOUND', verification: 'UNVERIFIED_HEURISTIC' })
const extraction = (fields: Partial<Record<api.OcrFieldKey, api.OcrField>>, engine: string): api.OcrExtraction => ({
  engineUsed: engine, pageCount: 1, selectedPage: 1, ocrConfidence: 0.9, regions: [{ page: 1, text: 'x', confidence: 0.9, bbox: [1, 2, 3, 4] }], manualReview: { recommended: false, reasons: [] }, processingMs: 5,
  fields: { chequeNumber: f('123456', 0.97), bankName: f(null, null), ifsc: f(null, null), accountNumber: f(null, null), payeeName: f(null, null), amountNumeric: f(null, null), amountWords: f(null, null), chequeDate: f(null, null), ...fields },
})
const model = (recogniser: string, h: string): api.DualOcrModel => ({ recogniser, recogniserSha256: h.repeat(64), detector: 'PP-OCRv5_mobile_det', detectorSha256: 'd'.repeat(64), version: 'paddleocr 3.7.0', note: null, engineUsed: recogniser })
const completed = (over: Partial<api.DualOcrRun> = {}): api.DualOcrRun => ({
  chequeId: 'c1', status: 'COMPLETED', runId: 'run-1', runNumber: 1, architecture: 'SHARED_V5_DETECTION', startedAt: '2026-11-30T10:00:00Z', completedAt: '2026-11-30T10:00:05Z', errorCode: null,
  baseline: { model: model('PP-OCRv5_mobile_rec', 'a'), extraction: extraction({ payeeName: f('Baseline Payee', 0.6), accountNumber: f('999900000001', 0.8), chequeDate: f('2026-11-20', 0.7) }, 'v5') },
  candidate: { model: model('PP-OCRv6_small_rec', 'c'), extraction: extraction({ payeeName: f('Candidate Payee', 0.95), accountNumber: f('999900000001', 0.9) }, 'v6') },
  sharedDetection: {}, selections: [], notice: 'n', ...over,
})
const confs = (): api.ConfirmationsResponse => ({ chequeId: 'c1', fields: [{ field: 'PAYEE_NAME', ocr: null, current: { version: 2, status: 'CORRECTED', value: 'x', confirmedBy: 'op', confirmedAt: '' }, suggestion: null }] })

const renderIt = (canWrite = true, onChanged = vi.fn()) => render(<DualOcrPanel chequeId="c1" token="t" canWrite={canWrite} onChanged={onChanged} />)
const row = (key: string) => document.querySelector(`tr[data-field="${key}"]`) as HTMLElement

beforeEach(() => {
  vi.clearAllMocks()
  status.mockResolvedValue({ enabled: true })
  getRun.mockResolvedValue(completed())
  getConfs.mockResolvedValue(confs())
})

describe('DualOcrPanel', () => {
  it('renders nothing and loads nothing while the feature flag is off', async () => {
    status.mockResolvedValue({ enabled: false })
    const { container } = renderIt()
    await waitFor(() => expect(status).toHaveBeenCalled())
    expect(container).toBeEmptyDOMElement()
    expect(getRun).not.toHaveBeenCalled()
  })

  it('stays hidden when the flag cannot be read (the standard screen is unaffected)', async () => {
    status.mockRejectedValue(new Error('down'))
    const { container } = renderIt()
    await waitFor(() => expect(status).toHaveBeenCalled())
    expect(container).toBeEmptyDOMElement()
  })

  it('labels the baseline and the experimental model and shows each value with its own confidence', async () => {
    renderIt()
    expect(await screen.findByText('Experimental Dual-OCR comparison')).toBeInTheDocument()
    expect(screen.getByText('PP-OCRv5 Mobile (baseline)')).toBeInTheDocument()
    expect(screen.getByText('PP-OCRv6 Small (experimental)')).toBeInTheDocument()
    const payee = row('payeeName')
    expect(within(payee).getByText('Baseline Payee (60%)')).toBeInTheDocument()
    expect(within(payee).getByText('Candidate Payee (95%)')).toBeInTheDocument()
    expect(screen.getByText(/weights aaaaaaaaaaaa/)).toBeInTheDocument()
    expect(screen.getByText(/weights cccccccccccc/)).toBeInTheDocument()
  })

  it('shows field-level agreement and disagreement', async () => {
    renderIt()
    await screen.findByText('Experimental Dual-OCR comparison')
    expect(within(row('payeeName')).getByText('Differ')).toBeInTheDocument()
    expect(within(row('accountNumber')).getByText('Agree')).toBeInTheDocument()
    expect(within(row('chequeDate')).getByText('Only one model read a value')).toBeInTheDocument()
    expect(within(row('ifsc')).getByText('Neither read a value')).toBeInTheDocument()
  })

  it('never selects anything or recommends a model, whatever the confidences are', async () => {
    renderIt()
    await screen.findByText('Experimental Dual-OCR comparison')
    expect(select).not.toHaveBeenCalled()
    expect(screen.queryByText(/recommended|best|preferred|winner/i)).not.toBeInTheDocument()
    expect(screen.getByText(/does not mean a more correct reading/)).toBeInTheDocument()
  })

  it('saves the PP-OCRv6 Small value only after the operator presses its button, with the current confirmation version', async () => {
    const onChanged = vi.fn()
    select.mockResolvedValue({} as api.ConfirmationFieldState)
    renderIt(true, onChanged)
    await screen.findByText('Experimental Dual-OCR comparison')
    await userEvent.click(screen.getByRole('button', { name: 'Use PP-OCRv6 Small value for Payee' }))
    await waitFor(() => expect(select).toHaveBeenCalledWith('t', 'c1', { runId: 'run-1', field: 'PAYEE_NAME', source: 'CANDIDATE', value: undefined, expectedVersion: 2 }))
    expect(onChanged).toHaveBeenCalled()
  })

  it('saves the PP-OCRv5 value and a typed value with their own source', async () => {
    select.mockResolvedValue({} as api.ConfirmationFieldState)
    renderIt()
    await screen.findByText('Experimental Dual-OCR comparison')
    await userEvent.click(screen.getByRole('button', { name: 'Use PP-OCRv5 value for Account number' }))
    await waitFor(() => expect(select).toHaveBeenLastCalledWith('t', 'c1', expect.objectContaining({ field: 'ACCOUNT_NUMBER', source: 'BASELINE' })))
    await userEvent.click(screen.getByRole('button', { name: 'Enter Payee manually' }))
    await userEvent.type(screen.getByLabelText('Payee value'), 'Typed Name')
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))
    await waitFor(() => expect(select).toHaveBeenLastCalledWith('t', 'c1', expect.objectContaining({ field: 'PAYEE_NAME', source: 'MANUAL', value: 'Typed Name' })))
  })

  it('cannot pick a model that read nothing for that field', async () => {
    renderIt()
    await screen.findByText('Experimental Dual-OCR comparison')
    expect(screen.getByRole('button', { name: 'Use PP-OCRv6 Small value for Cheque date' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Use PP-OCRv5 value for Cheque date' })).toBeEnabled()
  })

  it('shows the chosen source after a selection and offers no choices to a view-only user', async () => {
    getRun.mockResolvedValue(completed({ selections: [{ field: 'PAYEE_NAME', source: 'CANDIDATE', confirmationVersion: 3, selectedBy: 'op', selectedAt: '' }] }))
    renderIt(false)
    expect(await screen.findByText('Chosen: PP-OCRv6 Small')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Use PP-OCR/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Use Dual-OCR for Extraction/ })).not.toBeInTheDocument()
  })

  it('reloads and explains when the field was changed by someone else', async () => {
    select.mockRejectedValue(new api.ApiError(409, 'This field was changed by someone else.'))
    renderIt()
    await screen.findByText('Experimental Dual-OCR comparison')
    await userEvent.click(screen.getByRole('button', { name: 'Use PP-OCRv5 value for Payee' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('changed by someone else')
    expect(getRun).toHaveBeenCalledTimes(2)
  })

  it('runs a comparison on request and reports a failed run without touching the standard result', async () => {
    getRun.mockResolvedValue({ ...completed(), status: 'NOT_RUN', baseline: null, candidate: null, runId: null })
    runIt.mockResolvedValue(completed())
    renderIt()
    expect(await screen.findByText(/No comparison has been run/)).toBeInTheDocument()
    getRun.mockResolvedValue(completed())
    await userEvent.click(screen.getByRole('button', { name: 'Use Dual-OCR for Extraction' }))
    expect(await screen.findByText('PP-OCRv5 Mobile (baseline)')).toBeInTheDocument()
    expect(runIt).toHaveBeenCalledWith('t', 'c1')
  })

  it('after a timed-out request it reloads, so a run the server did finish is shown', async () => {
    getRun.mockResolvedValueOnce({ ...completed(), status: 'NOT_RUN', baseline: null, candidate: null, runId: null })
    runIt.mockRejectedValue(new api.ApiError(504, 'Gateway Time-out'))
    renderIt()
    await screen.findByText(/No comparison has been run/)
    getRun.mockResolvedValue(completed())
    await userEvent.click(screen.getByRole('button', { name: 'Use Dual-OCR for Extraction' }))
    expect(await screen.findByText('PP-OCRv6 Small (experimental)')).toBeInTheDocument()
  })

  it('shows a failed run clearly', async () => {
    getRun.mockResolvedValue({ ...completed(), status: 'FAILED', errorCode: 'DUAL_SERVICE_UNAVAILABLE', baseline: null, candidate: null })
    renderIt()
    expect(await screen.findByText(/last comparison failed \(DUAL_SERVICE_UNAVAILABLE\)/)).toBeInTheDocument()
  })

  it('shows the cheque preview with region outlines from the chosen model on request', async () => {
    renderIt()
    await screen.findByText('Experimental Dual-OCR comparison')
    expect(screen.queryByTestId('viewer')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Show cheque and regions' }))
    expect(await screen.findByTestId('viewer')).toBeInTheDocument()
    await userEvent.selectOptions(screen.getByLabelText('Regions read by'), 'candidate')
    expect(screen.getByTestId('viewer')).toBeInTheDocument()
  })
})
