import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { DecisionPanel } from './DecisionPanel'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getDecision: vi.fn(), computeDecision: vi.fn() }))
const getDecision = vi.mocked(api.getDecision)
const computeDecision = vi.mocked(api.computeDecision)
beforeEach(() => vi.clearAllMocks())

const NOTICE = 'A recommendation, not a decision. Indicators are not proof of fraud. A person must review the evidence.'
const base: api.DecisionView = {
  chequeId: 'c1', runNumber: 1, status: 'COMPLETED', recommendation: 'MANUAL_REVIEW', riskCategory: 'NOT_ASSESSABLE', decidingGate: 'G4', decisionMode: 'RECOMMENDATION_ONLY',
  policyVersion: 'm8.policy.unconfirmed', engineVersion: 'm8.engine.1', stale: false, completedAt: '2026-11-30T10:00:00Z', errorCode: null, notice: NOTICE,
  limitations: ['RECOMMENDATION_ONLY', 'INDICATORS_ARE_NOT_PROOF_OF_FRAUD'],
  evidenceStatus: { m5: 'COMPLETE', m5RunId: 'a', m5Overall: 'ALL_PASSED', fraud: 'COMPLETE', fraudRunId: 'b', reviewPriority: 'NONE_RAISED', coverageComplete: false, coverageGaps: ['CONFIRMATION_INCOMPLETE:PAYEE_NAME'], modules: [] },
  reasons: [
    { code: 'CONFIRMATION_INCOMPLETE', category: 'DATA_QUALITY', effect: 'BLOCKS_APPROVAL', source: 'M5', refs: ['confirmation:PAYEE_NAME'], codes: ['UNCONFIRMED'], textKey: 'decision.reason.confirmation_incomplete' },
    { code: 'MODULE_NOT_ASSESSED', category: 'COVERAGE', effect: 'INFORMATIONAL', source: 'M6', refs: ['m6.module:SIGNATURE'], codes: ['MODULE_DISABLED'], textKey: 'decision.reason.module_not_assessed' },
    { code: 'M6_VERIFIED_FINDING', category: 'VERIFIED_FACT', effect: 'FORCES_REVIEW', source: 'M6', refs: ['m6.finding:DUPLICATE/M5_DUPLICATE_FILE_SHA256'], codes: ['M5_DUPLICATE_FILE_SHA256'], textKey: 'decision.reason.m6_verified_finding' },
  ],
}

describe('DecisionPanel (ADMIN / REVIEWER recommendation, never a decision)', () => {
  it('shows a manual-review recommendation, the evidence status apart from it, and fixed-wording reasons with their codes', async () => {
    getDecision.mockResolvedValue(base)
    render(<DecisionPanel chequeId="c1" token="t" canRun />)
    expect(await screen.findByText('Send to manual review')).toBeInTheDocument()
    expect(screen.getByText('Recommendation for a person')).toBeInTheDocument()
    expect(screen.getByText('Not enough assessed evidence')).toBeInTheDocument()
    expect(screen.getByText(/Evidence status \(separate from the recommendation\)/)).toBeInTheDocument()
    expect(screen.getByText('Verified facts')).toBeInTheDocument()
    expect(screen.getByText(/A required value has not been confirmed by an operator/)).toBeInTheDocument()
    expect(screen.getByText(/module disabled/)).toBeInTheDocument()
    expect(screen.getByText(NOTICE)).toBeInTheDocument()
  })

  it('never shows a score, probability, confidence, approval or rejection wording for a manual-review result', async () => {
    getDecision.mockResolvedValue(base)
    render(<DecisionPanel chequeId="c1" token="t" canRun />)
    await screen.findByText('Send to manual review')
    const t = document.body.textContent ?? ''
    expect(t).not.toMatch(/probab|score|confidence|%|\bapproved\b|\brejected\b|fraudulent/i)
    expect(t).not.toMatch(/\d+(\.\d+)?\s*(%|\/\s*100)/)
  })

  it('words an APPROVE recommendation as "no concern identified", not as an approval or as verification', async () => {
    getDecision.mockResolvedValue({ ...base, recommendation: 'APPROVE', riskCategory: 'NO_CONCERN_IDENTIFIED', reasons: [], evidenceStatus: { ...base.evidenceStatus!, coverageComplete: true, coverageGaps: [] } })
    render(<DecisionPanel chequeId="c1" token="t" canRun />)
    expect(await screen.findByText('No concern identified under the configured checks')).toBeInTheDocument()
    expect(screen.getByText('No concern identified (this is not verification)')).toBeInTheDocument()
    expect(document.body.textContent).not.toMatch(/\bapproved\b/i)
  })

  it('B-2 words an APPROVE as "No concern identified under the configured checks" and never as genuine, verified or approved', async () => {
    getDecision.mockResolvedValue({ ...base, recommendation: 'APPROVE', riskCategory: 'NO_CONCERN_IDENTIFIED', reasons: [], evidenceStatus: { ...base.evidenceStatus!, coverageComplete: true, coverageGaps: [] } })
    render(<DecisionPanel chequeId="c1" token="t" canRun />)
    expect(await screen.findByText('No concern identified under the configured checks')).toBeInTheDocument()
    expect(document.body.textContent).not.toMatch(/genuine|authentic|safe|approved|verified(?! fact)/i)
  })

  it('B-3 never presents a rejection recommendation, even if one were received', async () => {
    getDecision.mockResolvedValue({ ...base, recommendation: 'REJECT' })
    render(<DecisionPanel chequeId="c1" token="t" canRun />)
    expect(await screen.findByText('Rejection recommendations are not enabled in this release')).toBeInTheDocument()
    expect(document.body.textContent).not.toMatch(/recommended for rejection|reject this cheque/i)
  })

  it('offers to compute when nothing has been computed, and shows the result', async () => {
    getDecision.mockResolvedValue({ ...base, status: 'NOT_RUN', runNumber: null, recommendation: null, riskCategory: null, reasons: null, evidenceStatus: null })
    computeDecision.mockResolvedValue(base)
    render(<DecisionPanel chequeId="c1" token="t" canRun />)
    expect(await screen.findByText('No recommendation has been computed for this cheque.')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Compute recommendation' }))
    expect(await screen.findByText('Send to manual review')).toBeInTheDocument()
    expect(computeDecision).toHaveBeenCalledWith('t', 'c1')
    expect(screen.getByRole('button', { name: 'Recompute recommendation' })).toBeInTheDocument()
  })

  it('shows the backend message when the engine is not enabled', async () => {
    getDecision.mockResolvedValue({ ...base, status: 'NOT_RUN', runNumber: null, recommendation: null, riskCategory: null, reasons: null, evidenceStatus: null })
    computeDecision.mockRejectedValue(new api.ApiError(409, 'The decision engine is not enabled.'))
    render(<DecisionPanel chequeId="c1" token="t" canRun />)
    await userEvent.click(await screen.findByRole('button', { name: 'Compute recommendation' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('The decision engine is not enabled.')
  })

  it('flags a stale recommendation and a failed computation without inventing a result', async () => {
    getDecision.mockResolvedValue({ ...base, stale: true })
    const { unmount } = render(<DecisionPanel chequeId="c1" token="t" canRun />)
    expect(await screen.findByText(/Inputs changed since this recommendation/)).toBeInTheDocument()
    unmount()
    getDecision.mockResolvedValue({ ...base, status: 'FAILED', errorCode: 'DECISION_ENGINE_ERROR', reasons: null, evidenceStatus: null, stale: false })
    render(<DecisionPanel chequeId="c1" token="t" canRun />)
    expect(await screen.findByText(/could not be computed \(DECISION_ENGINE_ERROR\)/)).toBeInTheDocument()
  })

  it('does not offer the compute button to a user who cannot run it', async () => {
    getDecision.mockResolvedValue(base)
    render(<DecisionPanel chequeId="c1" token="t" canRun={false} />)
    await waitFor(() => expect(getDecision).toHaveBeenCalled())
    await screen.findByText('Send to manual review')
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })
})
