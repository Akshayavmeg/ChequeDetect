import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { ValidationSection } from './ValidationSection'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getValidation: vi.fn(), runValidation: vi.fn() }))
const getValidation = vi.mocked(api.getValidation)
const runValidation = vi.mocked(api.runValidation)

const result = (rule: api.RuleName, outcome: api.Outcome, over: Partial<api.RuleResultView> = {}): api.RuleResultView => ({
  rule, outcome, severity: outcome === 'FAIL' ? 'WARNING' : 'INFO', manualReview: outcome === 'FAIL' || outcome === 'INCONCLUSIVE', codes: [], evidence: [],
  policy: null, references: [], detail: null, ...over,
})
const ev = (input: string, source: string, role: api.EvidenceItem['role'] = 'INPUT'): api.EvidenceItem => ({ input, source, role, ocrConfidence: null, reliabilityFlagged: false })
const run = (over: Partial<api.ValidationRun> = {}): api.ValidationRun => ({
  chequeId: 'c1', runNumber: 1, status: 'COMPLETED', stale: false, overall: 'NEEDS_REVIEW', criticalFailure: false, manualReviewRequired: true,
  bankingSource: 'MOCK', ocrProcessedAt: null, rulesVersion: 'm5.final', results: [], ...over,
})
const NOT_RUN: api.ValidationRun = run({ runNumber: null, status: 'NOT_RUN', stale: null, overall: null, criticalFailure: null, manualReviewRequired: null, bankingSource: null, rulesVersion: null })

const renderIt = (canRun = true, refreshKey = 0) => render(<ValidationSection chequeId="c1" token="t" canRun={canRun} refreshKey={refreshKey} />)

beforeEach(() => {
  vi.clearAllMocks()
  getValidation.mockResolvedValue(NOT_RUN)
})

describe('ValidationSection', () => {
  it('says validation has not been run and offers to run it', async () => {
    renderIt()
    expect(await screen.findByText(/has not been run/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Run validation' })).toBeInTheDocument()
  })

  it('runs the validation and shows each rule with its outcome, reasons and evidence labels', async () => {
    runValidation.mockResolvedValue(run({
      results: [
        result('ACCOUNT_STATUS', 'PASS', { evidence: [ev('accountNumber', 'OPERATOR_CONFIRMED'), ev('accountRecord', 'AUTHORITATIVE_DATA', 'REFERENCE')] }),
        result('PAYEE_MATCH', 'INCONCLUSIVE', { codes: ['PAYEE_NOT_CONFIRMED'], evidence: [ev('payeeName', 'OCR_UNVERIFIED'), ev('expectedPayee', 'OPERATOR_PROVIDED', 'REFERENCE')] }),
        result('IFSC_BANK', 'PASS', { evidence: [ev('ifsc', 'OCR_EVALUATED_RULE'), ev('bankName', 'OCR_PROXY', 'INFORMATIONAL')] }),
      ],
    }))
    renderIt()
    await userEvent.click(await screen.findByRole('button', { name: 'Run validation' }))
    const list = await screen.findByRole('list', { name: 'Validation results' })
    const rows = Array.from(list.children) as HTMLElement[] // top-level rows only (reasons are nested list items)
    expect(rows).toHaveLength(3)
    expect(within(rows[0]).getByText('Passed')).toBeInTheDocument()
    expect(within(rows[0]).getByText(/operator confirmed, mock banking data/)).toBeInTheDocument()
    expect(within(rows[1]).getByText('Inconclusive')).toBeInTheDocument()
    expect(within(rows[1]).getByText('The payee has not been confirmed.')).toBeInTheDocument()
    expect(within(rows[1]).getByText(/OCR \(unverified\), operator provided/)).toBeInTheDocument()
    expect(within(rows[1]).getByText(/A person should check this result/)).toBeInTheDocument()
    expect(within(rows[2]).getByText(/OCR \(tested rule\)/)).toBeInTheDocument()
    expect(within(rows[2]).queryByText(/indicative/)).not.toBeInTheDocument() // informational evidence is not a basis
    expect(runValidation).toHaveBeenCalledWith('t', 'c1')
    expect(screen.getByRole('button', { name: 'Re-run validation' })).toBeInTheDocument()
  })

  it('shows the mock-data badge, the review banner and the standing "not a decision" note', async () => {
    getValidation.mockResolvedValue(run({ results: [result('DUPLICATE', 'PASS')] }))
    renderIt()
    expect(await screen.findByText('Mock banking data')).toBeInTheDocument()
    expect(screen.getByText(/Review needed/)).toBeInTheDocument()
    expect(screen.getByText(/not a fraud assessment or an approval decision/)).toBeInTheDocument()
    expect(screen.queryByText(/approved|rejected/i)).not.toBeInTheDocument()
  })

  it('shows a duplicate failure with the matching cheque record', async () => {
    getValidation.mockResolvedValue(run({
      results: [result('DUPLICATE', 'FAIL', { codes: ['DUPLICATE_FILE_SHA256'], references: [{ type: 'CHEQUE', id: '11111111-1111-1111-1111-111111111111', matchedOn: 'FILE_SHA256' }] })],
    }))
    renderIt()
    expect(await screen.findByText('Failed')).toBeInTheDocument()
    expect(screen.getByText('The same file was uploaded for another cheque.')).toBeInTheDocument()
    expect(screen.getByText('11111111-1111-1111-1111-111111111111')).toBeInTheDocument()
  })

  it('labels the date policy as a development assumption', async () => {
    getValidation.mockResolvedValue(run({
      results: [result('CHEQUE_DATE', 'FAIL', { codes: ['CHEQUE_EXPIRED', 'DATE_POLICY_UNCONFIRMED'], policy: { id: 'IN-DEFAULT-3M', status: 'DEVELOPMENT_ASSUMPTION' } })],
    }))
    renderIt()
    expect(await screen.findByText('The cheque is older than the validity period.')).toBeInTheDocument()
    expect(screen.getAllByText(/development assumption/).length).toBeGreaterThan(0)
  })

  it('warns when the inputs changed since the last run', async () => {
    getValidation.mockResolvedValue(run({ stale: true, results: [result('IFSC_BANK', 'PASS')] }))
    renderIt()
    expect(await screen.findByText(/Inputs changed since this run/)).toBeInTheDocument()
  })

  it('re-reads the run when a confirmation changed', async () => {
    const { rerender } = renderIt(true, 0)
    await screen.findByText(/has not been run/)
    rerender(<ValidationSection chequeId="c1" token="t" canRun refreshKey={1} />)
    await waitFor(() => expect(getValidation).toHaveBeenCalledTimes(2))
  })

  it('is read-only for reviewers: results visible, no run button', async () => {
    getValidation.mockResolvedValue(run({ results: [result('IFSC_BANK', 'PASS')] }))
    renderIt(false)
    expect(await screen.findByText('IFSC & bank')).toBeInTheDocument()
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })

  it('shows errors from loading and from running', async () => {
    getValidation.mockRejectedValue(new api.ApiError(500, 'Could not load the validation result.'))
    renderIt()
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load the validation result.')
    runValidation.mockRejectedValue(new api.ApiError(409, 'OCR has not completed for this cheque.'))
    await userEvent.click(screen.getByRole('button', { name: 'Run validation' }))
    expect(await screen.findByText('OCR has not completed for this cheque.')).toBeInTheDocument()
  })
})
