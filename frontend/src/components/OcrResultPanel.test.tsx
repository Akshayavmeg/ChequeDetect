import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { OcrResultPanel } from './OcrResultPanel'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getOcr: vi.fn(), fetchChequeImage: vi.fn(), startOcr: vi.fn(), getConfirmations: vi.fn(), getFraudReferral: vi.fn(), getValidation: vi.fn(), runValidation: vi.fn(), putConfirmation: vi.fn(), getProgress: vi.fn(), getFieldDetection: vi.fn() }))
const getOcr = vi.mocked(api.getOcr)
const startOcr = vi.mocked(api.startOcr)

// invented, generic values
const f = (value: string | null, confidence: number | null, status: api.FieldStatus = 'DETECTED', verification: api.Verification = 'UNVERIFIED_HEURISTIC'): api.OcrField => ({ value, confidence, status, verification })
const MISSING = f(null, null, 'NOT_FOUND')
const state = (over: Partial<api.OcrState>): api.OcrState => ({
  chequeId: 'c1', status: 'OCR_COMPLETED', errorCode: null, retryable: false, processedAt: null, manualReviewRecommended: false, result: null, ...over,
})
const result = (over: Partial<api.OcrExtraction> = {}): api.OcrExtraction => ({
  engineUsed: 'paddleocr', pageCount: 1, selectedPage: 1, ocrConfidence: 0.95, regions: [], processingMs: 1,
  manualReview: { recommended: false, reasons: [] },
  fields: {
    chequeNumber: f('123456', 0.97, 'DETECTED', 'EVALUATED_RULE'), bankName: f('AXIS BANK', null, 'DETECTED', 'PROXY_CONSISTENCY'),
    ifsc: f('UTIB0001234', 0.98, 'DETECTED', 'EVALUATED_RULE'), accountNumber: MISSING, payeeName: MISSING, amountNumeric: MISSING, amountWords: MISSING, chequeDate: MISSING,
  },
  ...over,
})
const renderPanel = (canStart = true) => render(<OcrResultPanel chequeId="c1" token="t" canStart={canStart} />)

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(api.fetchChequeImage).mockRejectedValue(new api.ApiError(403, 'no'))   // the image behaviour has its own tests below and in ChequeImageViewer.test
  // the M5 sections inside the modal are tested separately; keep them quiet here
  vi.mocked(api.getProgress).mockResolvedValue({ chequeId: 'c1', percent: 33, currentStage: 'OCR', allDone: false, anyFailed: false, stages: [] })   // progress has its own tests
  vi.mocked(api.getFieldDetection).mockResolvedValue({ chequeId: 'c1', status: 'DISABLED', runId: null, errorCode: null, result: null, states: [], notice: '' })
  vi.mocked(api.getConfirmations).mockResolvedValue({ chequeId: 'c1', fields: [] })
  vi.mocked(api.getFraudReferral).mockResolvedValue({ chequeId: 'c1', status: 'NOT_ANALYSED' })
  vi.mocked(api.getValidation).mockResolvedValue({ chequeId: 'c1', runNumber: null, status: 'NOT_RUN', stale: null, overall: null, criticalFailure: null, manualReviewRequired: null, bankingSource: null, ocrProcessedAt: null, rulesVersion: null, results: [] })
})

describe('OcrResultPanel', () => {
  it('shows extracted fields, explicit missing values and the basis of each value', async () => {
    getOcr.mockResolvedValue(state({ result: result() }))
    renderPanel()
    expect(await screen.findByText('123456')).toBeInTheDocument()
    expect(screen.getByText('UTIB0001234')).toBeInTheDocument()
    expect(screen.getByText('97%')).toBeInTheDocument()
    expect(screen.getAllByText('Not found')).toHaveLength(5)
    expect(screen.getAllByText('Tested rule')).toHaveLength(2)
    expect(screen.getAllByText(/Unverified/).length).toBeGreaterThan(0)
    expect(screen.getByText(/not a fraud score/i)).toBeInTheDocument()
    expect(screen.queryByText(/Manual review recommended/)).not.toBeInTheDocument()
  })

  it('flags manual review with readable reasons and shows an unknown bank explicitly', async () => {
    const r = result({ manualReview: { recommended: true, reasons: ['CANARA_CHEQUE_NUMBER_UNRELIABLE', 'BANK_UNKNOWN_OR_UNSUPPORTED'] } })
    r.fields.bankName = f(null, null, 'UNSUPPORTED', 'PROXY_CONSISTENCY')
    r.fields.chequeNumber = MISSING
    getOcr.mockResolvedValue(state({ result: r, manualReviewRecommended: true }))
    renderPanel()
    expect(await screen.findByText('Manual review recommended')).toBeInTheDocument()
    expect(screen.getByText(/unreliable for this bank/)).toBeInTheDocument()
    expect(screen.getByText('Unknown / unsupported')).toBeInTheDocument()
  })

  it('polls while processing and then shows the result', async () => {
    getOcr.mockResolvedValueOnce(state({ status: 'OCR_PROCESSING' })).mockResolvedValue(state({ result: result() }))
    renderPanel()
    expect(await screen.findByText(/Reading the cheque/)).toBeInTheDocument()
    expect(await screen.findByText('123456', {}, { timeout: 4000 })).toBeInTheDocument()
  })

  it('offers a retry after a transient failure and starts a new run', async () => {
    getOcr.mockResolvedValue(state({ status: 'OCR_FAILED', errorCode: 'AI_SERVICE_UNAVAILABLE', retryable: true }))
    startOcr.mockResolvedValue(undefined)
    renderPanel()
    expect(await screen.findByRole('alert')).toHaveTextContent('not available right now')
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
    expect(startOcr).toHaveBeenCalledWith('t', 'c1')
  })

  it('does not offer a retry for a non-retryable failure', async () => {
    getOcr.mockResolvedValue(state({ status: 'OCR_FAILED', errorCode: 'AI_REJECTED_UNREADABLE_FILE', retryable: false }))
    renderPanel()
    expect(await screen.findByRole('alert')).toHaveTextContent('could not be read')
    expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument()
  })

  it('reviewers (view-only) get no start or retry button', async () => {
    getOcr.mockResolvedValue(state({ status: 'UPLOADED' }))
    const { unmount } = renderPanel(false)
    expect(await screen.findByText(/has not been read yet/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Read cheque' })).not.toBeInTheDocument()
    unmount()
    getOcr.mockResolvedValue(state({ status: 'OCR_FAILED', errorCode: 'AI_SERVICE_TIMEOUT', retryable: true }))
    renderPanel(false)
    await waitFor(() => expect(screen.getByRole('alert')).toBeInTheDocument())
    expect(screen.queryByRole('button', { name: 'Retry' })).not.toBeInTheDocument()
  })

  it('shows an error when the state cannot be loaded', async () => {
    getOcr.mockRejectedValue(new api.ApiError(500, 'Could not load the reading result.'))
    renderPanel()
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load')
  })

  describe('image and field highlighting', () => {
    const regions = [
      { page: 1, text: 'UTIB0001234', confidence: 0.9, bbox: [100, 20, 300, 60] },
      { page: 1, text: 'Pay: Test Payee Alpha', confidence: 0.9, bbox: [110, 120, 520, 170] },
      { page: 1, text: 'A/c 912345678901', confidence: 0.9, bbox: [110, 200, 400, 240] },
      { page: 1, text: 'Ref 912345678901', confidence: 0.9, bbox: [110, 260, 400, 300] },
    ]
    const withFields = () => {
      const r = result({ regions })
      r.fields.chequeNumber = MISSING
      r.fields.bankName = MISSING
      r.fields.ifsc = f('UTIB0001234', 0.98, 'DETECTED', 'EVALUATED_RULE')
      r.fields.payeeName = f('Test Payee Alpha', 0.62)
      r.fields.accountNumber = f('912345678901', 0.95)
      return r
    }
    const showImage = async () => {
      URL.createObjectURL = vi.fn(() => 'blob:c1')
      URL.revokeObjectURL = vi.fn()
      vi.mocked(api.fetchChequeImage).mockResolvedValue(new Blob([new Uint8Array([1, 2, 3])], { type: 'image/png' }))
      const img = (await screen.findByRole('img')) as HTMLImageElement
      Object.defineProperty(img, 'naturalWidth', { value: 1000 })
      Object.defineProperty(img, 'naturalHeight', { value: 500 })
      fireEvent.load(img)
    }
    const row = (name: string) => screen.getByText(name, { selector: 'td' }).closest('tr') as HTMLElement

    it('shows the cheque image above the table, with each field marked extracted, low confidence or not available', async () => {
      getOcr.mockResolvedValue(state({ result: withFields() }))
      vi.mocked(api.fetchChequeImage).mockResolvedValue(new Blob([new Uint8Array([1])], { type: 'image/png' }))
      URL.createObjectURL = vi.fn(() => 'blob:c1'); URL.revokeObjectURL = vi.fn()
      renderPanel()
      await showImage()
      const image = screen.getByRole('region', { name: 'Cheque image' })
      const table = screen.getByRole('table')
      expect(image.compareDocumentPosition(table) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()      // the image comes first
      expect(row('IFSC').getAttribute('data-quality')).toBe('EXTRACTED')
      expect(within(row('IFSC')).getByText('Extracted')).toBeInTheDocument()
      expect(row('Payee').getAttribute('data-quality')).toBe('LOW_CONFIDENCE')
      expect(within(row('Payee')).getByText('Low confidence')).toBeInTheDocument()
      expect(row('Cheque date').getAttribute('data-quality')).toBe('UNAVAILABLE')
      expect(within(row('Cheque date')).getByText('Not available')).toBeInTheDocument()
    })

    it('says in words which fields are outlined and why the others are not (never an invented highlight)', async () => {
      getOcr.mockResolvedValue(state({ result: withFields() }))
      renderPanel()
      await showImage()
      expect(within(row('IFSC')).getByText('Outlined on the image')).toBeInTheDocument()
      expect(within(row('Payee')).getByText('Outlined on the image')).toBeInTheDocument()
      expect(within(row('Account number')).getByText(/Location not identified \(the value appears in 2 places\)/)).toBeInTheDocument()
      expect(within(row('Cheque date')).queryByText(/Outlined/)).not.toBeInTheDocument()
      expect(screen.getAllByTestId('field-box').map((b) => b.getAttribute('data-field')).sort()).toEqual(['ifsc', 'payeeName'])
    })

    it('keeps the reading confidence separate from fraud: labelled as reading confidence, with no fraud wording on the page', async () => {
      getOcr.mockResolvedValue(state({ result: withFields() }))
      renderPanel()
      await showImage()
      expect(screen.getByRole('columnheader', { name: 'Reading confidence' })).toBeInTheDocument()
      expect(screen.getByText(/Reading confidence is not a fraud score/)).toBeInTheDocument()
      expect(screen.getByText(/below 90%/)).toBeInTheDocument()
      expect(screen.queryByText(/risk|probability of fraud|fraud likelihood/i)).not.toBeInTheDocument()
    })

    it('for a PDF, still lists every extracted detail and explains why nothing is outlined', async () => {
      getOcr.mockResolvedValue(state({ result: withFields() }))
      vi.mocked(api.fetchChequeImage).mockResolvedValue(new Blob(['%PDF'], { type: 'application/pdf' }))
      renderPanel()
      expect(await screen.findByText(/This file is a PDF/)).toBeInTheDocument()
      expect(screen.getByText('UTIB0001234')).toBeInTheDocument()
      expect(within(row('IFSC')).getByText('Not shown (PDF file)')).toBeInTheDocument()
      expect(screen.queryByTestId('field-box')).not.toBeInTheDocument()
    })

    it('when the account may not view the image, still shows the table and says so', async () => {
      getOcr.mockResolvedValue(state({ result: withFields() }))
      renderPanel()
      expect(await screen.findByText(/not available to your account/)).toBeInTheDocument()
      expect(screen.getByText('UTIB0001234')).toBeInTheDocument()
      expect(within(row('IFSC')).getByText('Not shown (no image)')).toBeInTheDocument()
    })
  })
})
