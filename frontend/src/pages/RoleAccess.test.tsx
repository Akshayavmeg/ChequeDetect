import { render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../auth/AuthContext'
import { App } from '../App'
import * as api from '../lib/api'

vi.mock('../lib/api', async (orig) => ({
  ...(await orig<typeof api>()),
  getOverviewStats: vi.fn(), listCheques: vi.fn(), listAuditLogs: vi.fn(), listUsers: vi.fn(), getSettings: vi.fn(), listReviewCases: vi.fn(), listReviewSuggestions: vi.fn(),
  checkBackendHealth: vi.fn(), getDualOcrStatus: vi.fn(), getEnhanceStatus: vi.fn(), getFieldDetectionStatus: vi.fn(), uploadCheque: vi.fn(), getCheque: vi.fn(), claimReviewCase: vi.fn(),
  getDecision: vi.fn(), getFraudAnalysis: vi.fn(), getFraudReferral: vi.fn(), getProgress: vi.fn(), getOcr: vi.fn(),
}))
const m = <K extends keyof typeof api>(k: K) => vi.mocked(api[k] as never) as unknown as ReturnType<typeof vi.fn>
type Role = 'ADMIN' | 'OPERATOR' | 'REVIEWER'

const ROUTES: { path: string; heading: string | RegExp; roles: Role[] }[] = [
  { path: '/', heading: /Good (Morning|Afternoon|Evening)/, roles: ['ADMIN', 'OPERATOR', 'REVIEWER'] },
  { path: '/upload', heading: 'Upload Cheque', roles: ['OPERATOR'] },
  { path: '/cheques', heading: 'Cheque Processing', roles: ['ADMIN', 'OPERATOR', 'REVIEWER'] },
  { path: '/manual-review', heading: 'Manual Review', roles: ['ADMIN', 'REVIEWER'] },
  { path: '/fraud-analysis', heading: 'Fraud Detection', roles: ['ADMIN', 'OPERATOR', 'REVIEWER'] },
  { path: '/funds-availability', heading: 'Funds Availability', roles: ['ADMIN', 'OPERATOR', 'REVIEWER'] },
  { path: '/signature-analysis', heading: 'Signature Analysis', roles: ['ADMIN', 'OPERATOR', 'REVIEWER'] },
  { path: '/reports', heading: 'Reports', roles: ['ADMIN'] },
  { path: '/audit-logs', heading: 'Audit Logs', roles: ['ADMIN'] },
  { path: '/users', heading: 'Users & Roles', roles: ['ADMIN'] },
  { path: '/settings', heading: 'Settings', roles: ['ADMIN'] },
]
const SIDEBAR: Record<Role, string[]> = {
  ADMIN: ['Overview', 'Cheque Processing', 'Manual Review', 'Fraud Detection', 'Funds Availability', 'Signature Analysis', 'Reports', 'Audit Logs', 'Users & Roles', 'Settings'],
  OPERATOR: ['Overview', 'Upload Cheque', 'Cheque Processing', 'Fraud Detection', 'Funds Availability', 'Signature Analysis'],
  REVIEWER: ['Overview', 'Cheque Processing', 'Manual Review', 'Fraud Detection', 'Funds Availability', 'Signature Analysis'],
}

function renderAs(role: Role, path: string) {
  sessionStorage.setItem('massmutual.session', JSON.stringify({ username: `${role.toLowerCase()}.demo`, role, accessToken: 't' }))
  return render(<MemoryRouter initialEntries={[path]}><AuthProvider><App /></AuthProvider></MemoryRouter>)
}
const stats = { totalCheques: 0, byStatus: {}, uploadsPerDay: [], days: 7, reviewCasesByStatus: {}, fraudChequesByPriority: {}, fraudRunsTotal: 0, decisionChequesByRecommendation: {}, avgOcrSeconds: null, ocrDurationSamples: 0, timeZone: 'UTC', modulesEnabled: {} }
const chequeRow = { chequeId: 'c1', status: 'OCR_COMPLETED', originalFilename: 'a.png', contentType: 'image/png', fileSizeBytes: 1, uploadedBy: 'u', uploadedAt: '2026-12-01T10:00:00Z' }

beforeEach(() => {
  sessionStorage.clear(); localStorage.clear(); vi.clearAllMocks()
  m('getOverviewStats').mockResolvedValue(stats)
  m('listCheques').mockResolvedValue({ content: [chequeRow], page: 0, size: 100, totalElements: 1, totalPages: 1 })
  m('listAuditLogs').mockResolvedValue({ content: [], page: 0, size: 25, totalElements: 0, totalPages: 0, actions: [] })
  m('listUsers').mockResolvedValue([]); m('getSettings').mockResolvedValue([])
  m('listReviewCases').mockResolvedValue([]); m('listReviewSuggestions').mockResolvedValue([])
  m('checkBackendHealth').mockResolvedValue({ status: 'UP' })
  for (const k of ['getDualOcrStatus', 'getEnhanceStatus', 'getFieldDetectionStatus'] as const) m(k).mockResolvedValue({ enabled: false })
})

describe.each(['ADMIN', 'OPERATOR', 'REVIEWER'] as Role[])('%s', (role) => {
  it('sees exactly its own sidebar items', async () => {
    renderAs(role, '/')
    const links = within(await screen.findByLabelText('Primary')).getAllByRole('link').map((l) => l.textContent)
    expect(links).toEqual(SIDEBAR[role])
  })

  it.each(ROUTES)('opening $path by URL', async ({ path, heading, roles }) => {
    renderAs(role, path)
    if (roles.includes(role)) {
      expect(await screen.findByRole('heading', { level: 1, name: heading })).toBeInTheDocument()
    } else {
      // a direct URL does not render the page: the user is sent to the overview
      expect(await screen.findByText(/Good (Morning|Afternoon|Evening)/)).toBeInTheDocument()
      expect(screen.queryByRole('heading', { level: 1, name: heading })).not.toBeInTheDocument()
    }
  })
})

describe('separation of duties in the UI', () => {
  it('an administrator who types /upload is redirected and nothing can be uploaded', async () => {
    renderAs('ADMIN', '/upload')
    expect(await screen.findByText(/Good (Morning|Afternoon|Evening)/)).toBeInTheDocument()
    expect(screen.queryByLabelText('Cheque file')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Upload cheque' })).not.toBeInTheDocument()
    expect(m('uploadCheque')).not.toHaveBeenCalled()
  })

  it('an operator uploads; the upload form is present', async () => {
    renderAs('OPERATOR', '/upload')
    expect(await screen.findByLabelText('Cheque file')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Upload cheque' })).toBeInTheDocument()
  })

  it('an administrator sees the review queue but cannot claim; a reviewer can', async () => {
    const pending = { caseId: 'k1', chequeId: 'c1', chequeFile: 'a.png', caseNumber: 1, status: 'PENDING', openedReason: 'OPERATOR_REFERRAL', openedBy: 'operator.demo', openedAt: '2026-12-01T10:00:00Z', assignedTo: null, assignedAt: null, outcome: null, completedAt: null, version: 0 }
    m('listReviewCases').mockResolvedValue([pending])
    const admin = renderAs('ADMIN', '/manual-review')
    expect(await screen.findByText(/a.png · case 1/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Claim' })).not.toBeInTheDocument()
    admin.unmount(); sessionStorage.clear()
    renderAs('REVIEWER', '/manual-review')
    expect(await screen.findByRole('button', { name: 'Claim' })).toBeInTheDocument()
  })

  it('an operator sees fraud findings but never requests the risk recommendation; a reviewer does', async () => {
    m('getFraudAnalysis').mockResolvedValue({ chequeId: 'c1', runNumber: null, status: 'NOT_RUN', errorCode: null, reviewPriority: null, priorityContributions: [], modules: [], findings: [], modulesNotAssessed: [], context: null, stale: null, startedAt: null, completedAt: null, notice: 'n' })
    m('getDecision').mockResolvedValue({ chequeId: 'c1', runNumber: null, status: 'NOT_RUN', recommendation: null, riskCategory: null, notice: 'n', reasons: [], limitations: [], evidenceStatus: null, stale: null, completedAt: null, errorCode: null })
    const u = renderAs('OPERATOR', '/fraud-analysis')
    await screen.findByText('a.png')
    expect(screen.getByRole('heading', { name: 'Fraud Detection' })).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Recommendation' })).not.toBeInTheDocument()
    expect(m('getDecision')).not.toHaveBeenCalled()
    u.unmount(); sessionStorage.clear()
    renderAs('REVIEWER', '/fraud-analysis')
    await waitFor(() => expect(screen.getByRole('button', { name: /Open analysis for a.png/ })).toBeInTheDocument())
  })
})
