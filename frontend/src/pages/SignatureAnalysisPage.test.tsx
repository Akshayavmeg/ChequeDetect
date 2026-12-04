import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../auth/AuthContext'
import * as api from '../lib/api'
import { SignatureAnalysisPage } from './SignatureAnalysisPage'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), listCheques: vi.fn(), runSignatureAnalysis: vi.fn() }))
const listCheques = vi.mocked(api.listCheques)
const run = vi.mocked(api.runSignatureAnalysis)
const rec = (id: string, name: string, status: string): api.ChequeRecord => ({ chequeId: id, status, originalFilename: name, contentType: 'image/png', fileSizeBytes: 1, uploadedBy: 'op', uploadedAt: '2026-11-28T10:00:00Z' })
const PNG = 'data:image/png;base64,iVBORw0KGgo='
const base = (o: Partial<api.SignatureAnalysis>): api.SignatureAnalysis => ({
  chequeId: 'c1', analyzedAt: '2026-12-02T10:00:00Z', ocrChequeNumber: '083655', chequeNumberBasis: 'operator-confirmed', ocrAccountNumber: '30002010108841', accountBasis: 'operator-confirmed', model: { name: 'Siamese Neural Network', version: 'v-test' },
  extraction: { status: 'EXTRACTED', usable: true, warnings: [], quality: {}, image: PNG },
  reference: { status: 'FOUND', chequeNumber: '083655', accountNumber: '30002010108841', count: 1, image: PNG, specimen: 'signature_001.png' },
  comparison: { status: 'MATCH', similarityPercent: 87.4, similarity: 0.71, thresholds: { match: 0.6, mismatch: 0.2 } },
  warnings: [], limitations: ['The score is a model similarity score, not a probability that a signature is authentic.'], ...o,
})

function renderPage() {
  sessionStorage.setItem('massmutual.session', JSON.stringify({ username: 'op', role: 'OPERATOR', accessToken: 't' }))
  return render(<MemoryRouter><AuthProvider><SignatureAnalysisPage /></AuthProvider></MemoryRouter>)
}
async function analyse() {
  listCheques.mockResolvedValue({ content: [rec('c1', 'first.png', 'OCR_COMPLETED')], page: 0, size: 20, totalElements: 1, totalPages: 1 })
  renderPage()
  await userEvent.click(await screen.findByRole('button', { name: 'Analyse signature' }))
}
beforeEach(() => { sessionStorage.clear(); vi.clearAllMocks() })

describe('SignatureAnalysisPage', () => {
  it('shows the score, the status, both panels and the not-a-probability statement', async () => {
    run.mockResolvedValue(base({}))
    await analyse()
    expect(await screen.findByText('87%')).toBeInTheDocument()
    expect(screen.getByText('MATCH')).toBeInTheDocument()
    expect(screen.getByAltText('Signature extracted from the cheque')).toBeInTheDocument()
    expect(screen.getByAltText('Reference signature')).toBeInTheDocument()
    expect(screen.getByText(/not a probability that the signature is authentic/)).toBeInTheDocument()
    expect(screen.getByRole('progressbar', { name: 'Signature Similarity Score' })).toHaveAttribute('aria-valuenow', '87.4')
  })
  it('NOT AVAILABLE without a reference: no score, no reference image', async () => {
    run.mockResolvedValue(base({ ocrChequeNumber: null, reference: { status: 'NOT_AVAILABLE', chequeNumber: null, accountNumber: null, count: 0, image: null, specimen: null },
      comparison: { status: 'NOT_AVAILABLE', similarityPercent: null, similarity: null, thresholds: null }, warnings: ['NO_CHEQUE_NUMBER'] }))
    await analyse()
    expect(await screen.findByText('NOT AVAILABLE', { selector: 'span.rounded-full' })).toBeInTheDocument()
    expect(screen.getByText('—')).toBeInTheDocument()
    expect(screen.queryByAltText('Reference signature')).not.toBeInTheDocument()
    expect(screen.getByText(/No cheque number is available/)).toBeInTheDocument()
  })
  it('REFERENCE NOT FOUND when the account has no reference', async () => {
    run.mockResolvedValue(base({ reference: { status: 'NOT_FOUND', chequeNumber: null, accountNumber: null, count: 0, image: null, specimen: null }, comparison: { status: 'NOT_AVAILABLE', similarityPercent: null, similarity: null, thresholds: null }, warnings: ['NO_REFERENCE_FOR_CHEQUE'] }))
    await analyse()
    expect(await screen.findByText('REFERENCE NOT FOUND')).toBeInTheDocument()
  })
  it('shows the extracted and reference cheque numbers, and an ambiguous reference is not used', async () => {
    run.mockResolvedValue(base({}))
    await analyse()
    expect(await screen.findByLabelText('Extracted cheque number')).toHaveTextContent('083655')
    expect(screen.getByText('Reference cheque number')).toBeInTheDocument()
    expect(screen.getByText(/does not verify the account holder/)).toBeInTheDocument()
  })
  it('AMBIGUOUS reference: no reference image, no score, a clear message', async () => {
    run.mockResolvedValue(base({ reference: { status: 'AMBIGUOUS', chequeNumber: null, accountNumber: null, count: 2, image: null, specimen: null }, comparison: { status: 'NOT_AVAILABLE', similarityPercent: null, similarity: null, thresholds: null }, warnings: ['AMBIGUOUS_REFERENCE'] }))
    await analyse()
    expect(await screen.findByText(/no reference was chosen/)).toBeInTheDocument()
    expect(screen.queryByAltText('Reference signature')).not.toBeInTheDocument()
  })
  it('INCONCLUSIVE on a poor-quality crop explains why', async () => {
    run.mockResolvedValue(base({ comparison: { status: 'INCONCLUSIVE', similarityPercent: 40, similarity: 0.3, thresholds: null }, warnings: ['POOR_QUALITY_SIGNATURE'] }))
    await analyse()
    expect(await screen.findByText('INCONCLUSIVE')).toBeInTheDocument()
    expect(screen.getByText(/too small, faint or blurred/)).toBeInTheDocument()
  })
  it('shows an error when the service fails', async () => {
    run.mockRejectedValue(new api.ApiError(502, 'The signature service is not reachable.'))
    await analyse()
    expect(await screen.findByRole('alert')).toHaveTextContent('not reachable')
  })
})
