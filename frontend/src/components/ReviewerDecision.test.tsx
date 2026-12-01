import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { ReviewerDecision } from './ReviewerDecision'

// The real api module runs against a stubbed fetch, so open -> claim -> complete is exercised end to end.
const calls: { url: string; method: string; body: unknown }[] = []
let cases: api.ReviewCaseSummary[] = []
let completeFails: { status: number; message: string } | null = null
const json = (status: number, body: unknown) => Promise.resolve(new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } }))
const m = {
  completeReviewCase: { get calls() { return calls.filter((c) => c.url.endsWith('/complete')) } },
  openReviewCase: { get calls() { return calls.filter((c) => c.url.endsWith('/case')) } },
}
const kase = (over: Partial<api.ReviewCaseSummary> = {}): api.ReviewCaseSummary => ({
  caseId: 'k1', chequeId: 'c1', chequeFile: 'f.png', caseNumber: 1, status: 'PENDING', openedReason: 'REVIEWER_OPENED', openedBy: 'reviewer.demo', openedAt: 't',
  assignedTo: null, assignedAt: null, outcome: null, completedAt: null, version: 0, ...over,
})
const renderIt = () => render(<ReviewerDecision chequeId="c1" token="t" me="reviewer.demo" />)

beforeEach(() => {
  calls.length = 0
  cases = []
  completeFails = null
  vi.stubGlobal('fetch', (url: string, init?: RequestInit) => {
    const method = init?.method ?? 'GET'
    calls.push({ url, method, body: init?.body ? JSON.parse(String(init.body)) : undefined })
    if (url.includes('/manual-review/cases?')) return json(200, cases)
    if (url.endsWith('/case')) return json(200, kase())
    if (url.endsWith('/claim')) return json(200, kase({ status: 'IN_REVIEW', assignedTo: 'reviewer.demo', version: 1 }))
    if (url.endsWith('/complete')) {
      if (completeFails) return json(completeFails.status, { message: completeFails.message })
      const b = calls[calls.length - 1].body as { outcome: api.ReviewOutcome }
      return json(200, kase({ status: 'COMPLETED', outcome: b.outcome, version: 2 }))
    }
    return json(404, { message: 'unexpected ' + url })
  })
})

describe('ReviewerDecision', () => {
  it('approves after confirmation with an optional note, using open, claim and complete, then shows a success notice', async () => {
    renderIt()
    await userEvent.click(await screen.findByRole('button', { name: /Approve/ }))
    expect(m.completeReviewCase.calls).toHaveLength(0) // nothing happens before the confirmation
    await userEvent.type(screen.getByLabelText(/Review note/), 'looks right')
    await userEvent.click(screen.getByRole('button', { name: 'Confirm approval' }))
    await waitFor(() => expect(m.completeReviewCase.calls).toHaveLength(1))
    expect(m.completeReviewCase.calls[0].body).toEqual({ outcome: 'APPROVED', comment: 'looks right', expectedVersion: 1 })
    expect(m.openReviewCase.calls).toHaveLength(1)
    expect(await screen.findByRole('status')).toHaveTextContent('Cheque approved.')
  })

  it('requires a reason to reject and sends nothing without one', async () => {
    renderIt()
    await userEvent.click(await screen.findByRole('button', { name: /Reject/ }))
    await userEvent.click(screen.getByRole('button', { name: 'Confirm rejection' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('A reason is required')
    expect(m.completeReviewCase.calls).toHaveLength(0)
    await userEvent.type(screen.getByLabelText(/Reason for rejection/), 'amount mismatch')
    await userEvent.click(screen.getByRole('button', { name: 'Confirm rejection' }))
    await waitFor(() => expect(m.completeReviewCase.calls).toHaveLength(1))
    expect(m.completeReviewCase.calls[0].body).toEqual({ outcome: 'REJECTED', comment: 'amount mismatch', expectedVersion: 1 })
    expect(await screen.findByRole('status')).toHaveTextContent('Cheque rejected.')
  })

  it('shows the backend error and keeps the dialog open when the decision is refused', async () => {
    completeFails = { status: 409, message: 'Approval cannot be recorded: VALIDATION_NOT_RUN' }
    renderIt()
    await userEvent.click(await screen.findByRole('button', { name: /Approve/ }))
    await userEvent.click(screen.getByRole('button', { name: 'Confirm approval' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('VALIDATION_NOT_RUN')
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })

  it('offers no buttons once a final decision exists and shows the status', async () => {
    cases = [kase({ status: 'COMPLETED', outcome: 'REJECTED', completedAt: 't2', assignedTo: 'reviewer.demo' })]
    renderIt()
    expect(await screen.findByText('Rejected')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Approve/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Reject/ })).not.toBeInTheDocument()
  })

  it('does not take over a case another reviewer is working', async () => {
    cases = [kase({ status: 'IN_REVIEW', assignedTo: 'reviewer2.demo' })]
    renderIt()
    await userEvent.click(await screen.findByRole('button', { name: /Approve/ }))
    await userEvent.click(screen.getByRole('button', { name: 'Confirm approval' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('reviewer2.demo')
    expect(m.completeReviewCase.calls).toHaveLength(0)
  })
})
