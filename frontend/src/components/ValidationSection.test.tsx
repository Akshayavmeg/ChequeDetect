import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { ValidationSection } from './ValidationSection'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getValidation: vi.fn(), runValidation: vi.fn(), getFieldValidation: vi.fn() }))
const getValidation = vi.mocked(api.getValidation)
const runValidation = vi.mocked(api.runValidation)
const getFieldValidation = vi.mocked(api.getFieldValidation)

const run = (over: Partial<api.ValidationRun> = {}): api.ValidationRun => ({
  chequeId: 'c1', runNumber: 1, status: 'COMPLETED', stale: false, overall: 'NEEDS_REVIEW', criticalFailure: false, manualReviewRequired: true,
  bankingSource: 'MOCK', ocrProcessedAt: null, rulesVersion: 'm5.final',
  // legacy rule results still come back from the API; they must not be displayed in this section
  results: [{ rule: 'DUPLICATE', outcome: 'FAIL', severity: 'WARNING', manualReview: true, codes: ['DUPLICATE_FILE_SHA256'], evidence: [], policy: null, references: [], detail: null }], ...over,
})
const NOT_RUN: api.ValidationRun = run({ runNumber: null, status: 'NOT_RUN', stale: null, overall: null, criticalFailure: null, manualReviewRequired: null, bankingSource: null, rulesVersion: null, results: [] })

const CODES = ['ACCOUNT_HOLDER_NAME', 'ACCOUNT_NUMBER_HISTORICAL', 'ACCOUNT_NUMBER', 'PAYEE_NAME', 'AMOUNT_FIGURES', 'AMOUNT_WORDS', 'CHEQUE_DATE', 'CHEQUE_NUMBER', 'BANK_NAME', 'IFSC', 'FIGURES_VS_WORDS', 'DUPLICATE_CHEQUE']
const fv = (tag: string): api.FieldValidation => ({
  runId: 'r', runNumber: 1, validatedAt: '2026-11-28T06:30:00Z', bankingSource: 'MOCK', reused: false,
  summary: { total: CODES.length, assessed: CODES.length, match: CODES.length, mismatch: 0, partialMatch: 0, inconclusive: 0, unavailable: 0 },
  rows: CODES.map((code) => ({ code, group: 'ACCOUNT' as const, priority: 'HIGH' as const, field: code, extracted: `${tag}-${code}`, extractedBasis: 'OCR reading (unconfirmed)', reference: 'ref', normalized: null,
    referenceSource: 'Banking reference records (MOCK)', referenceProvenance: 'MOCK', result: 'MATCH' as const, explanation: 'why', matchType: null })),
})

const renderIt = (canRun = true, refreshKey = 0, id = 'c1') => render(<ValidationSection chequeId={id} token="t" canRun={canRun} refreshKey={refreshKey} />)

beforeEach(() => {
  vi.clearAllMocks()
  getValidation.mockResolvedValue(NOT_RUN)
  getFieldValidation.mockResolvedValue(null)
})

describe('ValidationSection', () => {
  it('has the heading, the run button and the five cards (Not run) before any validation', async () => {
    renderIt()
    expect(screen.getByRole('heading', { name: 'Validation' })).toBeInTheDocument()
    expect(await screen.findByRole('button', { name: 'Run validation' })).toBeInTheDocument()
    expect(await screen.findAllByRole('article')).toHaveLength(5)
  })

  it('shows exactly the five rule cards, in order, and none of the eight-field cards', async () => {
    getValidation.mockResolvedValue(run())
    getFieldValidation.mockResolvedValue(fv('c1'))
    renderIt()
    await screen.findByRole('article', { name: 'Cheque Series Validation' })
    expect(screen.getAllByRole('article').map((c) => c.getAttribute('aria-label'))).toEqual(
      ['Cheque Series Validation', 'Account Status Validation', 'Cheque Date Window Validation', 'Payee Match Validation', 'Duplicate Cheque Validation'])
    expect(screen.queryByRole('list', { name: 'Validation results' })).toBeNull()
    for (const legacy of [/Account Holder Name/, /Bank Name & IFSC/, /Amount in Figures$/, /Cheque number & series/i, /IFSC & bank/i, /Review needed/i]) {
      expect(screen.queryByText(legacy)).toBeNull()
    }
  })

  it('spans the full available width with one column on small screens and two on desktop', async () => {
    getFieldValidation.mockResolvedValue(fv('c1'))
    const { container } = renderIt()
    const section = container.querySelector('section[aria-label="Validation"]')!
    expect(section).toHaveClass('w-full')
    expect(section.className).not.toMatch(/max-w|\bw-\[/)
    expect(await screen.findByRole('list', { name: 'Validation checks' })).toHaveClass('grid-cols-1', 'lg:grid-cols-2')
  })

  it('keeps the header: run / re-run button and the mock-data indicator', async () => {
    getValidation.mockResolvedValue(run())
    getFieldValidation.mockResolvedValue(fv('c1'))
    renderIt()
    expect(await screen.findByText('Mock banking data')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Re-run validation' })).toBeInTheDocument()
    expect(screen.getByText(/not a fraud assessment or an approval decision/)).toBeInTheDocument()
  })

  it('re-runs the validation and refreshes the cards', async () => {
    getValidation.mockResolvedValue(run())
    getFieldValidation.mockResolvedValueOnce(fv('old')).mockResolvedValue(fv('new'))
    runValidation.mockResolvedValue(run({ runNumber: 2 }))
    renderIt()
    await screen.findAllByText('old-ACCOUNT_NUMBER')
    await userEvent.click(screen.getByRole('button', { name: 'Re-run validation' }))
    expect(runValidation).toHaveBeenCalledWith('t', 'c1')
    expect((await screen.findAllByText('new-ACCOUNT_NUMBER')).length).toBeGreaterThan(0)
  })

  it('does not offer to run when the user cannot', async () => {
    renderIt(false)
    await screen.findAllByRole('article')
    expect(screen.queryByRole('button', { name: /run validation/i })).toBeNull()
  })

  it('warns when inputs changed since the last run', async () => {
    getValidation.mockResolvedValue(run({ stale: true }))
    getFieldValidation.mockResolvedValue(fv('c1'))
    renderIt()
    expect(await screen.findByText(/Inputs changed since this run/)).toBeInTheDocument()
  })

  it('shows only the opened cheque’s values, and none of the previous cheque’s when the cheque changes', async () => {
    getFieldValidation.mockImplementation(async (_t, id) => fv(id))
    const { rerender } = renderIt(true, 0, 'c1')
    expect((await screen.findAllByText('c1-ACCOUNT_NUMBER')).length).toBe(1)
    getFieldValidation.mockImplementation(() => new Promise(() => {})) // c2 still loading
    rerender(<ValidationSection chequeId="c2" token="t" canRun refreshKey={0} />)
    expect(screen.queryByText('c1-ACCOUNT_NUMBER')).toBeNull()
  })

  it('shows plain errors when the validation cannot be loaded or run', async () => {
    getValidation.mockRejectedValue(new api.ApiError(500, 'Could not load the validation result.'))
    renderIt()
    expect((await screen.findAllByRole('alert'))[0]).toHaveTextContent('Could not load the validation result.')
  })
})
