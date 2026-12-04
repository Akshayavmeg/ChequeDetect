import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../auth/AuthContext'
import * as api from '../lib/api'
import { FraudAnalysisPage } from './FraudAnalysisPage'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), listCheques: vi.fn(), getFraudAnalysis: vi.fn(), startFraudAnalysis: vi.fn() }))
const listCheques = vi.mocked(api.listCheques)
const getRun = vi.mocked(api.getFraudAnalysis)

const rec = (id: string, name: string, status: string): api.ChequeRecord => ({ chequeId: id, status, originalFilename: name, contentType: 'image/png', fileSizeBytes: 1, uploadedBy: 'admin.demo', uploadedAt: '2026-11-28T10:00:00Z' })

function renderAs(role: 'ADMIN' | 'REVIEWER') {
  sessionStorage.setItem('massmutual.session', JSON.stringify({ username: `${role.toLowerCase()}.demo`, role, accessToken: 't' }))
  return render(<MemoryRouter><AuthProvider><FraudAnalysisPage /></AuthProvider></MemoryRouter>)
}

beforeEach(() => {
  sessionStorage.clear()
  vi.clearAllMocks()
  getRun.mockResolvedValue({ chequeId: 'c1', runNumber: null, status: 'NOT_RUN', errorCode: null, reviewPriority: null, priorityContributions: null, modules: [], findings: [], modulesNotAssessed: null, context: null, stale: null, startedAt: null, completedAt: null, notice: 'Indicators are not proof of fraud and are not a decision. A person must review the evidence.' })
})

describe('FraudAnalysisPage', () => {
  it('states that findings are an aid, not proof or a decision', async () => {
    listCheques.mockResolvedValue({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })
    renderAs('REVIEWER')
    expect(await screen.findByText(/not proof of fraud and they are not a decision/)).toBeInTheDocument()
    expect(await screen.findByText('No cheques ready')).toBeInTheDocument()
  })

  it('lists only cheques whose text has been read, and opens the analysis for one', async () => {
    listCheques.mockResolvedValue({ content: [rec('c1', 'first.png', 'OCR_COMPLETED'), rec('c2', 'second.png', 'UPLOADED')], page: 0, size: 20, totalElements: 2, totalPages: 1 })
    renderAs('REVIEWER')
    expect(await screen.findByText('first.png')).toBeInTheDocument()
    expect(screen.queryByText('second.png')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Open analysis for first.png' }))
    expect(await screen.findByText(/No fraud analysis has been run/)).toBeInTheDocument()
    expect(getRun).toHaveBeenCalledWith('t', 'c1')
    expect(screen.getByRole('button', { name: 'Run fraud checks' })).toBeInTheDocument()
  })

  it('an administrator can view findings but is offered no way to run an analysis', async () => {
    listCheques.mockResolvedValue({ content: [rec('c1', 'first.png', 'OCR_COMPLETED')], page: 0, size: 20, totalElements: 1, totalPages: 1 })
    renderAs('ADMIN')
    await userEvent.click(await screen.findByRole('button', { name: 'Open analysis for first.png' }))
    expect(await screen.findByText(/No fraud analysis has been run/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Run fraud checks' })).not.toBeInTheDocument()
  })

  it('shows a load error', async () => {
    listCheques.mockRejectedValue(new Error('Could not load cheques.'))
    renderAs('ADMIN')
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load cheques.')
  })
})
