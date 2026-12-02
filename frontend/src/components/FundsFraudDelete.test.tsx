import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../auth/AuthContext'
import * as api from '../lib/api'
import { FundsAvailabilityPage } from '../pages/FundsAvailabilityPage'
import { DeleteChequeDialog } from './DeleteChequeDialog'
import { FraudWorkspace } from './FraudWorkspace'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), listCheques: vi.fn(), getFundsAvailability: vi.fn(), deleteCheque: vi.fn(), getFraudAnalysis: vi.fn(), startFraudAnalysis: vi.fn(), runSignatureAnalysis: vi.fn() }))
const rec = (id: string, name: string, status: string): api.ChequeRecord => ({ chequeId: id, status, originalFilename: name, contentType: 'image/png', fileSizeBytes: 1, uploadedBy: 'op', uploadedAt: '2026-11-28T10:00:00Z' })
const funds = (o: Partial<api.FundsAvailability>): api.FundsAvailability => ({ chequeId: 'c1', status: 'SUFFICIENT_FUNDS', chequeNumber: '100001', referenceChequeNumber: '100001', chequeAmount: 42020, amountBasis: 'operator-confirmed', amountLowConfidence: false,
  availableBalance: 1000000, difference: 957980, shortfall: null, referenceSource: 'dataset :: Cheque 100001.tif', balanceImportedAt: '2026-12-03T10:00:00Z', reasons: [], notice: 'The balance is MOCK reference data from the project dataset, not a live or bank-confirmed balance. Insufficient funds is a financial condition, not evidence of fraud.', ...o })

beforeEach(() => { sessionStorage.clear(); vi.clearAllMocks(); sessionStorage.setItem('massmutual.session', JSON.stringify({ username: 'op', role: 'OPERATOR', accessToken: 't' })) })

describe('Funds Availability page', () => {
  async function open(result: api.FundsAvailability) {
    vi.mocked(api.listCheques).mockResolvedValue({ content: [rec('c1', 'first.png', 'OCR_COMPLETED')], page: 0, size: 20, totalElements: 1, totalPages: 1 })
    vi.mocked(api.getFundsAvailability).mockResolvedValue(result)
    render(<MemoryRouter><AuthProvider><FundsAvailabilityPage /></AuthProvider></MemoryRouter>)
    await userEvent.click(await screen.findByRole('button', { name: 'Check funds' }))
  }
  it('shows sufficient funds with the mock-balance notice', async () => {
    await open(funds({}))
    expect(await screen.findByText('SUFFICIENT FUNDS')).toBeInTheDocument()
    expect(screen.getByText('₹10,00,000')).toBeInTheDocument()
    expect(screen.getByText(/MOCK reference data/)).toBeInTheDocument()
  })
  it('shows the shortfall for insufficient funds and says it is not fraud', async () => {
    await open(funds({ status: 'INSUFFICIENT_FUNDS', chequeAmount: 1200000, difference: -200000, shortfall: 200000 }))
    expect(await screen.findByText('INSUFFICIENT FUNDS')).toBeInTheDocument()
    expect(screen.getByText('₹2,00,000')).toBeInTheDocument()
    expect(screen.getAllByText(/not evidence of fraud/).length).toBeGreaterThan(0)
  })
  it('shows NOT AVAILABLE with the reason when there is no balance', async () => {
    await open(funds({ status: 'NOT_AVAILABLE', availableBalance: null, difference: null, referenceChequeNumber: null, reasons: ['No record with this cheque number exists in the reference dataset.'] }))
    expect(await screen.findByText('NOT AVAILABLE')).toBeInTheDocument()
    expect(screen.getByText(/No record with this cheque number/)).toBeInTheDocument()
  })
})

describe('DeleteChequeDialog', () => {
  it('warns that deletion affects all users, can be cancelled, and calls the backend on confirm', async () => {
    const onClose = vi.fn(), onDeleted = vi.fn()
    vi.mocked(api.deleteCheque).mockResolvedValue()
    render(<DeleteChequeDialog chequeId="c1" name="first.png" token="t" onClose={onClose} onDeleted={onDeleted} />)
    expect(screen.getByText(/affects all users/)).toBeInTheDocument()
    await userEvent.type(screen.getByLabelText(/Reason/), 'uploaded twice')
    await userEvent.click(screen.getByRole('button', { name: 'Delete for everyone' }))
    expect(api.deleteCheque).toHaveBeenCalledWith('t', 'c1', 'uploaded twice')
    expect(onDeleted).toHaveBeenCalled()
    expect(onClose).not.toHaveBeenCalled()
  })
  it('does nothing when cancelled', async () => {
    const onClose = vi.fn()
    render(<DeleteChequeDialog chequeId="c1" name="first.png" token="t" onClose={onClose} onDeleted={vi.fn()} />)
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(onClose).toHaveBeenCalled()
    expect(api.deleteCheque).not.toHaveBeenCalled()
  })
})

describe('FraudWorkspace', () => {
  it('has exactly four modules, keeps Unusual Patterns idle and never shows financial checks', async () => {
    vi.mocked(api.getFraudAnalysis).mockResolvedValue({ chequeId: 'c1', runNumber: null, status: 'NOT_RUN', errorCode: null, reviewPriority: null, priorityContributions: null, modules: [], findings: [], modulesNotAssessed: null, context: null, stale: null, startedAt: null, completedAt: null, notice: '' })
    render(<FraudWorkspace chequeId="c1" token="t" canRun />)
    for (const t of ['Tampering Detection', 'Duplicate Cheque Detection', 'Signature Mismatch Detection', 'Unusual Patterns']) expect(await screen.findByRole('region', { name: t })).toBeInTheDocument()
    expect(screen.getByText(/intentionally idle/)).toBeInTheDocument()
    expect(screen.getByText('IDLE')).toBeInTheDocument()
    expect(screen.queryByText(/Funds|Account Status|Payee Match/i)).not.toBeInTheDocument()
  })
  it('shows an honest NOT AVAILABLE signature card without weights and the identity disclaimer', async () => {
    vi.mocked(api.getFraudAnalysis).mockResolvedValue({ chequeId: 'c1', runNumber: null, status: 'NOT_RUN', errorCode: null, reviewPriority: null, priorityContributions: null, modules: [], findings: [], modulesNotAssessed: null, context: null, stale: null, startedAt: null, completedAt: null, notice: '' })
    vi.mocked(api.startFraudAnalysis).mockResolvedValue({ chequeId: 'c1', runNumber: 1, status: 'RUNNING', errorCode: null, reviewPriority: null, priorityContributions: null, modules: [], findings: [], modulesNotAssessed: null, context: null, stale: null, startedAt: null, completedAt: null, notice: '' })
    vi.mocked(api.runSignatureAnalysis).mockResolvedValue({ chequeId: 'c1', analyzedAt: '', ocrChequeNumber: '100001', chequeNumberBasis: 'x', ocrAccountNumber: null, accountBasis: 'x', model: { name: 'Siamese Neural Network', version: null },
      extraction: { status: 'EXTRACTED', usable: true, warnings: [], quality: {}, image: null }, reference: { status: 'FOUND', chequeNumber: '100001', accountNumber: null, count: 1, image: null, specimen: null },
      comparison: { status: 'NOT_AVAILABLE', similarityPercent: null, similarity: null, thresholds: null }, warnings: ['MODEL_UNAVAILABLE'], limitations: [] })
    render(<FraudWorkspace chequeId="c1" token="t" canRun />)
    await userEvent.click(await screen.findByRole('button', { name: 'Run fraud checks' }))
    expect(await screen.findByText(/no trained weights/)).toBeInTheDocument()
    expect(screen.getByText(/does not independently verify the account holder/)).toBeInTheDocument()
  })
})
