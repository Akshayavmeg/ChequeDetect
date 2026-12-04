import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../auth/AuthContext'
import * as api from '../lib/api'
import { ManualReviewPage } from './ManualReviewPage'

vi.mock('../lib/api', async (orig) => ({
  ...(await orig<typeof api>()),
  listReviewCases: vi.fn(), listReviewSuggestions: vi.fn(), getReviewCase: vi.fn(), claimReviewCase: vi.fn(), releaseReviewCase: vi.fn(), addReviewNote: vi.fn(),
  disputeReviewField: vi.fn(), resolveReviewDispute: vi.fn(), completeReviewCase: vi.fn(), openReviewCase: vi.fn(), fetchChequeImage: vi.fn(), listAssessmentReports: vi.fn().mockResolvedValue([]), getAssessmentReport: vi.fn(),
}))
const m = <K extends keyof typeof api>(k: K) => vi.mocked(api[k] as never) as unknown as ReturnType<typeof vi.fn>

// invented, generic values
const summary = (over: Partial<api.ReviewCaseSummary> = {}): api.ReviewCaseSummary => ({ caseId: 'k1', chequeId: 'c1', chequeFile: 'scan-1.png', caseNumber: 1, status: 'PENDING', openedReason: 'OPERATOR_REFERRAL', openedBy: 'operator.demo', openedAt: '2026-12-01T10:00:00Z', assignedTo: null, assignedAt: null, outcome: null, completedAt: null, version: 0, ...over })
const detail = (over: Partial<api.ReviewCaseDetail> = {}, fresh: Partial<api.ReviewFreshness> = {}, s: Partial<api.ReviewCaseSummary> = {}): api.ReviewCaseDetail => ({
  summary: summary({ status: 'IN_REVIEW', assignedTo: 'reviewer.demo', ...s }), events: [{ type: 'OPENED', actor: 'operator.demo', at: '2026-12-01T10:00:00Z', detail: null }],
  freshness: { validationFresh: true, validationStatus: 'COMPLETED', validationCriticalFailure: false, decisionFresh: null, missingConfirmations: [], openDisputes: [], noConcernAllowed: true, blockers: [], ...fresh },
  cheque: { chequeId: 'c1', file: 'scan-1.png', contentType: 'image/png', uploadedAt: '', status: 'OCR_COMPLETED' }, ocr: null, dualOcr: null, enhancement: null,
  fieldDetection: { chequeId: 'c1', status: 'COMPLETED', runId: 'r1', errorCode: null, result: { imageSize: { width: 600, height: 200 }, detections: [{ class: 'date', score: 0.9, bbox: [10, 10, 100, 40] }], model: { name: 'm' } },
    states: [{ fieldClass: 'date', state: 'DETECTED', detections: 1, bestScore: 0.9, absenceConfirmedBy: null, absenceConfirmedAt: null, absenceNote: null, conflict: false },
      { fieldClass: 'payee', state: 'NOT_DETECTED_NEEDS_REVIEW', detections: 0, bestScore: null, absenceConfirmedBy: null, absenceConfirmedAt: null, absenceNote: null, conflict: false },
      { fieldClass: 'amount_words', state: 'FIELD_ABSENT_CONFIRMED', detections: 0, bestScore: null, absenceConfirmedBy: 'operator.demo', absenceConfirmedAt: '', absenceNote: 'x', conflict: false }], notice: 'n' },
  confirmations: null, validation: null, decision: null, fraud: null, sectionErrors: {}, notice: 'Recording an outcome records the reviewer\'s assessment only. It does not approve, reject or pay anything and triggers no downstream action.', ...over })

function renderAs(role: 'ADMIN' | 'REVIEWER', name = 'reviewer.demo') {
  sessionStorage.setItem('massmutual.session', JSON.stringify({ username: name, role, accessToken: 't' }))
  return render(<MemoryRouter><AuthProvider><ManualReviewPage /></AuthProvider></MemoryRouter>)
}

beforeEach(() => {
  sessionStorage.clear(); vi.clearAllMocks()
  m('listReviewCases').mockResolvedValue([summary()])
  m('listReviewSuggestions').mockResolvedValue([])
  m('fetchChequeImage').mockResolvedValue(new Blob(['x'], { type: 'text/plain' }))
})

describe('ManualReviewPage', () => {
  it('shows the queue by state and states that nothing is approved, rejected or paid', async () => {
    renderAs('REVIEWER')
    expect(await screen.findByText(/scan-1.png · case 1/)).toBeInTheDocument()
    expect(screen.getByText(/does not approve, reject or pay anything/)).toBeInTheDocument()
    for (const t of ['Pending', 'In review', 'Completed', 'Suggested']) expect(screen.getByRole('tab', { name: t })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /approve|reject|pay/i })).not.toBeInTheDocument()
  })

  it('claims a pending case and reloads the queue', async () => {
    m('claimReviewCase').mockResolvedValue(summary({ status: 'IN_REVIEW', assignedTo: 'reviewer.demo' }))
    renderAs('REVIEWER')
    await screen.findByText(/scan-1.png · case 1/)
    await userEvent.click(screen.getByRole('button', { name: 'Claim' }))
    await waitFor(() => expect(m('claimReviewCase')).toHaveBeenCalledWith('t', 'k1'))
    expect(m('listReviewCases').mock.calls.length).toBeGreaterThan(1)
  })

  it('shows suggestions and opens a case only when the reviewer presses the button', async () => {
    m('listReviewSuggestions').mockResolvedValue([{ chequeId: 'c9', chequeFile: 'scan-9.png', uploadedAt: '', reasons: ['VALIDATION_STALE'] }])
    m('openReviewCase').mockResolvedValue(summary())
    renderAs('REVIEWER')
    await userEvent.click(await screen.findByRole('tab', { name: 'Suggested' }))
    expect(await screen.findByText(/scan-9.png/)).toBeInTheDocument()
    expect(m('openReviewCase')).not.toHaveBeenCalled()
    await userEvent.click(screen.getByRole('button', { name: 'Open a review case' }))
    await waitFor(() => expect(m('openReviewCase')).toHaveBeenCalledWith('t', 'c9', 'VALIDATION_FLAG'))
  })

  it('shows the detail: freshness, the three field states (not-detected is NOT absence), history and no approve/reject/pay action', async () => {
    m('getReviewCase').mockResolvedValue(detail())
    renderAs('REVIEWER')
    await userEvent.click(await screen.findByText(/scan-1.png · case 1/))
    expect(await screen.findByText(/Evidence is fresh/)).toBeInTheDocument()
    const fd = screen.getByRole('region', { name: 'Field detection' })
    expect(within(fd).getByText(/date: Found by the detector/)).toBeInTheDocument()
    expect(within(fd).getByText(/payee: Not detected: needs review \(this is NOT proof the field is absent\)/)).toBeInTheDocument()
    expect(within(fd).getByText(/amount_words: Absence confirmed by an operator/)).toBeInTheDocument()
    expect(screen.getByRole('region', { name: 'History' })).toHaveTextContent('OPENED')
    expect(screen.queryByRole('button', { name: /approve|reject|pay/i })).not.toBeInTheDocument()
  })

  it('stale or missing evidence is shown as a blocker and the no-concern outcome cannot be chosen', async () => {
    m('getReviewCase').mockResolvedValue(detail({}, { validationFresh: false, validationStatus: 'COMPLETED', noConcernAllowed: false, blockers: ['VALIDATION_STALE', 'CONFIRMATIONS_MISSING'], missingConfirmations: ['AMOUNT'] }))
    renderAs('REVIEWER')
    await userEvent.click(await screen.findByText(/scan-1.png · case 1/))
    expect(await screen.findByText(/cannot be recorded yet/)).toBeInTheDocument()
    expect(screen.getByText(/out of date/)).toBeInTheDocument()
    expect(screen.getByText(/Missing confirmations: AMOUNT/)).toBeInTheDocument()
    expect(screen.getByRole('option', { name: /no concern identified/i })).toBeDisabled()
  })

  it('records an assessment with the version the reviewer saw, only for the assigned reviewer', async () => {
    m('getReviewCase').mockResolvedValue(detail({}, {}, { version: 3 }))
    m('completeReviewCase').mockResolvedValue(summary({ status: 'COMPLETED' }))
    renderAs('REVIEWER')
    await userEvent.click(await screen.findByText(/scan-1.png · case 1/))
    await userEvent.selectOptions(await screen.findByLabelText('Outcome'), 'ESCALATED')
    await userEvent.click(screen.getByRole('button', { name: 'Record my assessment' }))
    await waitFor(() => expect(m('completeReviewCase')).toHaveBeenCalledWith('t', 'k1', 'ESCALATED', '', 3))
  })

  it('a reviewer who is not the assignee cannot work the case', async () => {
    m('getReviewCase').mockResolvedValue(detail({}, {}, { assignedTo: 'someone.else' }))
    renderAs('REVIEWER')
    await userEvent.click(await screen.findByText(/scan-1.png · case 1/))
    await screen.findByText(/assigned to someone.else/)
    expect(screen.queryByRole('region', { name: 'Work this case' })).not.toBeInTheDocument()
  })

  it('shows a conflict message and reloads when the case changed under the reviewer', async () => {
    m('getReviewCase').mockResolvedValue(detail())
    m('completeReviewCase').mockRejectedValue(new api.ApiError(409, 'The case was changed by someone else. Reload and try again.'))
    renderAs('REVIEWER')
    await userEvent.click(await screen.findByText(/scan-1.png · case 1/))
    await userEvent.click(await screen.findByRole('button', { name: 'Record my assessment' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('changed by someone else')
    expect(m('getReviewCase').mock.calls.length).toBeGreaterThan(1)
  })

  it('marks a field disputed with a reason', async () => {
    m('getReviewCase').mockResolvedValue(detail())
    m('disputeReviewField').mockResolvedValue(summary())
    renderAs('REVIEWER')
    await userEvent.click(await screen.findByText(/scan-1.png · case 1/))
    await userEvent.selectOptions(await screen.findByLabelText('Disputed field'), 'payee')
    await userEvent.selectOptions(screen.getByLabelText('Dispute reason'), 'ILLEGIBLE')
    await userEvent.click(screen.getByRole('button', { name: 'Mark field as disputed' }))
    await waitFor(() => expect(m('disputeReviewField')).toHaveBeenCalledWith('t', 'k1', 'payee', 'ILLEGIBLE'))
  })

  it('filters the queue by search text and shows an error state instead of spinning forever', async () => {
    m('listReviewCases').mockResolvedValue([summary(), summary({ caseId: 'k2', caseNumber: 2, chequeFile: 'other.png' })])
    renderAs('REVIEWER')
    await screen.findByText(/scan-1.png · case 1/)
    await userEvent.type(screen.getByLabelText('Search cases'), 'other')
    expect(screen.queryByText(/scan-1.png · case 1/)).not.toBeInTheDocument()
    expect(screen.getByText(/other.png · case 2/)).toBeInTheDocument()
    await userEvent.clear(screen.getByLabelText('Search cases'))
    m('listReviewCases').mockRejectedValue(new Error('Could not load the review queue.'))
    await userEvent.click(screen.getByRole('tab', { name: 'In review' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load the review queue.')
    expect(screen.queryByText('Loading the queue…')).not.toBeInTheDocument()
  })

  it('shows an error, not an endless spinner, when the very first load of the queue fails', async () => {
    m('listReviewCases').mockRejectedValue(new Error('Could not load the review queue.'))
    renderAs('REVIEWER')
    expect(await screen.findByText('The queue could not be loaded')).toBeInTheDocument()
    expect(screen.queryByText('Loading the queue…')).not.toBeInTheDocument()
  })
})
