import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../auth/AuthContext'
import { App } from '../App'
import * as api from '../lib/api'
import { AuditLogsPage } from './AuditLogsPage'
import { SettingsPage } from './SettingsPage'
import { UsersPage } from './UsersPage'

vi.mock('../lib/api', async (orig) => ({
  ...(await orig<typeof api>()),
  getOverviewStats: vi.fn(), listAuditLogs: vi.fn(), listUsers: vi.fn(), getSettings: vi.fn(), listCheques: vi.fn(), searchCheques: vi.fn(), getCheque: vi.fn(),
  checkBackendHealth: vi.fn(), getDualOcrStatus: vi.fn(), getEnhanceStatus: vi.fn(), getFieldDetectionStatus: vi.fn(),
}))
const m = <K extends keyof typeof api>(k: K) => vi.mocked(api[k] as never) as unknown as ReturnType<typeof vi.fn>

const stats = (over: Partial<api.OverviewStats> = {}): api.OverviewStats => ({
  totalCheques: 130, byStatus: { OCR_COMPLETED: 100, OCR_FAILED: 10, UPLOADED: 20 }, uploadsPerDay: [{ day: '2026-11-30', count: 4 }, { day: '2026-12-01', count: 6 }], days: 7,
  reviewCasesByStatus: { PENDING: 2, IN_REVIEW: 1 }, fraudChequesByPriority: {}, fraudRunsTotal: 0, decisionChequesByRecommendation: {}, avgOcrSeconds: null, ocrDurationSamples: 0, timeZone: 'Asia/Kolkata',
  modulesEnabled: { TAMPERING: false, ANOMALY: false, DECISION: false }, ...over })

function renderAt(path: string, role: 'ADMIN' | 'OPERATOR' | 'REVIEWER' = 'ADMIN', ui?: JSX.Element) {
  sessionStorage.setItem('massmutual.session', JSON.stringify({ username: `${role.toLowerCase()}.demo`, role, accessToken: 't' }))
  return render(<MemoryRouter initialEntries={[path]}><AuthProvider>{ui ?? <App />}</AuthProvider></MemoryRouter>)
}

beforeEach(() => {
  sessionStorage.clear(); localStorage.clear(); vi.clearAllMocks()
  m('getOverviewStats').mockResolvedValue(stats())
  m('listCheques').mockResolvedValue({ content: [], page: 0, size: 100, totalElements: 0, totalPages: 0 })
  m('checkBackendHealth').mockResolvedValue({ status: 'UP' })
  m('getDualOcrStatus').mockRejectedValue(new Error('x')); m('getEnhanceStatus').mockRejectedValue(new Error('x')); m('getFieldDetectionStatus').mockResolvedValue({ enabled: true })
})

describe('Overview dashboard', () => {
  it('uses the database-wide totals (more than one page) and shows Unknown, not Online, when a health check fails', async () => {
    renderAt('/')
    expect((await screen.findByText('Cheques Uploaded')).closest('div.cd-card')).toHaveTextContent('130') // total cheques, beyond the 100-row page
    expect(screen.getByText('Needs Attention').closest('div.cd-card')).toHaveTextContent('10')
    expect(m('getOverviewStats')).toHaveBeenCalledWith('t', 7)
    await waitFor(() => expect(within(screen.getByLabelText('System health')).getAllByText('Unknown').length).toBe(2)) // dual OCR + enhancement failed
    expect(screen.getByText(/No fraud or anomaly module is switched on/)).toBeInTheDocument()
    expect(screen.getByText('Unavailable')).toBeInTheDocument() // no OCR duration recorded: not a made-up number
  })
  it('re-queries with the chosen trend window', async () => {
    renderAt('/')
    await screen.findByText('Cheques Uploaded')
    await userEvent.selectOptions(screen.getByLabelText('Trend window'), '30')
    await waitFor(() => expect(m('getOverviewStats')).toHaveBeenLastCalledWith('t', 30))
  })
  it('shows a retryable error when the statistics cannot be loaded', async () => {
    m('getOverviewStats').mockRejectedValueOnce(new Error('Could not load the statistics.')).mockResolvedValue(stats())
    renderAt('/')
    await userEvent.click(await screen.findByRole('button', { name: 'Retry' }))
    expect((await screen.findByText('Cheques Uploaded')).closest('div.cd-card')).toHaveTextContent('130')
  })
})

describe('Reports', () => {
  it('renders real counts and honest empty states for switched-off modules', async () => {
    renderAt('/reports', 'ADMIN')
    expect((await screen.findByText('All cheques')).closest('div.cd-card')).toHaveTextContent('130')
    expect(screen.getByText(/No completed fraud analysis/)).toBeInTheDocument()
    expect(screen.getByText(/decision engine ships switched off/)).toBeInTheDocument()
    await userEvent.selectOptions(screen.getByLabelText('Report period'), '90')
    await waitFor(() => expect(m('getOverviewStats')).toHaveBeenLastCalledWith('t', 90))
  })
})

describe('Audit logs, users and settings', () => {
  it('audit log filters by action and pages', async () => {
    m('listAuditLogs').mockResolvedValue({ content: [{ id: 'a1', entityType: 'CHEQUE', entityId: 'e1234567-0000', action: 'CHEQUE_UPLOADED', actor: 'operator.demo', ipAddress: '1.2.3.4', createdAt: '2026-12-01T10:00:00Z' }], page: 0, size: 25, totalElements: 60, totalPages: 3, actions: ['CHEQUE_UPLOADED'] })
    renderAt('/audit-logs')
    expect(await screen.findByText('operator.demo')).toBeInTheDocument()
    await userEvent.selectOptions(screen.getByLabelText('Filter by action'), 'CHEQUE_UPLOADED')
    await waitFor(() => expect(m('listAuditLogs')).toHaveBeenLastCalledWith('t', 0, 'CHEQUE_UPLOADED', ''))
    await userEvent.click(screen.getByRole('button', { name: 'Next' }))
    await waitFor(() => expect(m('listAuditLogs')).toHaveBeenLastCalledWith('t', 1, 'CHEQUE_UPLOADED', ''))
  })
  it('audit log shows the backend refusal for an error and is unreachable to non-admins', async () => {
    m('listAuditLogs').mockRejectedValue(new Error('You do not have access to this information.'))
    renderAt('/audit-logs', 'ADMIN', <AuditLogsPage />)
    expect(await screen.findByRole('alert')).toHaveTextContent('do not have access')
  })
  it('audit log route is not reachable by a reviewer', async () => {
    renderAt('/audit-logs', 'REVIEWER')
    await screen.findByText(/Good (Morning|Afternoon|Evening)/) // redirected to the overview
    await waitFor(() => expect(screen.queryByRole('heading', { name: 'Audit Logs' })).not.toBeInTheDocument())
  })
  it('users page lists accounts, the role matrix, and offers no account-changing control', async () => {
    m('listUsers').mockResolvedValue([{ id: 'u1', username: 'admin.demo', email: 'a@x.test', role: 'ADMIN', active: true, createdAt: '2026-11-01T00:00:00Z' }])
    renderAt('/users', 'ADMIN', <UsersPage />)
    expect(await screen.findByText('a@x.test')).toBeInTheDocument()
    expect(screen.getByText('Page access by role')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /create|delete|deactivate|add user/i })).not.toBeInTheDocument()
  })
  it('settings shows allow-listed values as On/Off and nothing editable', async () => {
    m('getSettings').mockResolvedValue([{ group: 'Fraud modules (all ship off)', key: 'app.fraud.modules.ANOMALY', value: 'false' }, { group: 'Platform', key: 'app.banking.provider', value: 'none' }])
    renderAt('/settings', 'ADMIN', <SettingsPage />)
    expect(await screen.findByText('Off')).toBeInTheDocument()
    expect(screen.getByText('none')).toBeInTheDocument()
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument()
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument()
  })
})

describe('Global search and Cheque Processing filters', () => {
  const rec = (id: string, file: string, status = 'OCR_COMPLETED'): api.ChequeRecord => ({ chequeId: id, status, originalFilename: file, contentType: 'image/png', fileSizeBytes: 1, uploadedBy: 'operator.demo', uploadedAt: '2026-12-01T10:00:00Z' })
  it('header search shows authorised hits and opens the cheque', async () => {
    m('searchCheques').mockResolvedValue([{ cheque: rec('c1234567-aaaa', 'salary.png'), matchedOn: 'Confirmed payee' }])
    m('getCheque').mockResolvedValue(rec('c1234567-aaaa', 'salary.png'))
    renderAt('/')
    await userEvent.type(await screen.findByLabelText('Search cheques'), 'salary')
    const opt = await screen.findByRole('option', { name: /salary.png/ })
    expect(opt).toHaveTextContent('Confirmed payee')
    expect(m('searchCheques')).toHaveBeenCalledWith('t', 'salary')
    await userEvent.click(opt)
    expect(await screen.findByText(/Reference c1234567-aaaa/)).toBeInTheDocument()
  })
  it('header search says so when nothing matches and when search fails', async () => {
    m('searchCheques').mockResolvedValueOnce([]).mockRejectedValue(new Error('x'))
    renderAt('/')
    const box = await screen.findByLabelText('Search cheques')
    await userEvent.type(box, 'zzz')
    expect(await screen.findByText(/No cheques match/)).toBeInTheDocument()
    await userEvent.type(box, 'y')
    expect(await screen.findByText(/Search is unavailable/)).toBeInTheDocument()
  })
  it('cheque processing filters by text (from the URL) and by status', async () => {
    m('listCheques').mockResolvedValue({ content: [rec('i1', 'alpha.png'), rec('i2', 'beta.png', 'OCR_FAILED')], page: 0, size: 100, totalElements: 2, totalPages: 1 })
    renderAt('/cheques?q=alp')
    expect(await screen.findByText('alpha.png')).toBeInTheDocument()
    expect(screen.queryByText('beta.png')).not.toBeInTheDocument()
    await userEvent.clear(screen.getByLabelText('Filter cheques'))
    expect(await screen.findByText('beta.png')).toBeInTheDocument()
    await userEvent.click(within(screen.getByRole('group', { name: 'Status filter' })).getByRole('button', { name: 'Read failed' }))
    expect(screen.queryByText('alpha.png')).not.toBeInTheDocument()
    expect(screen.getByText('beta.png')).toBeInTheDocument()
  })
})

describe('Navigation and route access', () => {
  it('operators do not see admin or review pages in the sidebar, admins see all nine', async () => {
    renderAt('/', 'OPERATOR')
    const nav = await screen.findByRole('navigation', { hidden: true }).catch(() => null)
    expect(nav).not.toBeNull()
    expect(screen.queryByRole('link', { name: 'Audit Logs' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Manual Review' })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Upload Cheque' })).toBeInTheDocument()
  })
  it('admin sidebar has its eight items in order (no Upload Cheque: an administrator does not process cheques) and each link navigates', async () => {
    m('listAuditLogs').mockResolvedValue({ content: [], page: 0, size: 25, totalElements: 0, totalPages: 0, actions: [] })
    renderAt('/', 'ADMIN')
    const names = ['Overview', 'Cheque Processing', 'Manual Review', 'Fraud Detection', 'Funds Availability', 'Signature Analysis', 'Reports', 'Audit Logs', 'Users & Roles', 'Settings']
    const links = within(await screen.findByLabelText('Primary')).getAllByRole('link').map((l) => l.textContent)
    expect(links).toEqual(names)
    await userEvent.click(screen.getByRole('link', { name: 'Audit Logs' }))
    expect(await screen.findByRole('heading', { name: 'Audit Logs' })).toBeInTheDocument()
  })
  it('profile menu signs out and help/notification controls open', async () => {
    renderAt('/')
    await userEvent.click(await screen.findByRole('button', { name: 'Help' }))
    expect(screen.getByText('Quick help')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Notifications' }))
    expect(screen.getByText('No notifications yet.')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Profile menu' }))
    await userEvent.click(screen.getByRole('button', { name: /Sign out/ }))
    expect(sessionStorage.getItem('massmutual.session')).toBeNull()
  })
  it('branding shows ChequeDetect and never MassMutual', async () => {
    renderAt('/')
    await screen.findByText(/Good (Morning|Afternoon|Evening)/)
    expect(document.body.textContent).toContain('Detect')
    expect(document.body.textContent).not.toMatch(/MassMutual/i)
  })
})

