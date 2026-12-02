import { render, screen, within } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { SixRuleCards } from './SixRuleCards'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getFieldValidation: vi.fn() }))
const get = vi.mocked(api.getFieldValidation)

const TITLES = ['Cheque Series Validation', 'Account Status Validation', 'Cheque Date Window Validation', 'Payee Match Validation', 'Duplicate Cheque Validation']

const rule = (r: api.RuleName, outcome: api.Outcome, over: Partial<api.RuleResultView> = {}): api.RuleResultView => ({
  rule: r, outcome, severity: 'INFO', manualReview: false, codes: [], evidence: [], policy: null, references: [], detail: null, ...over,
})
const run = (results: api.RuleResultView[], over: Partial<api.ValidationRun> = {}): api.ValidationRun => ({
  chequeId: 'c', runNumber: 1, status: 'COMPLETED', stale: false, overall: 'PASSED', criticalFailure: false, manualReviewRequired: false, bankingSource: 'MOCK', ocrProcessedAt: null, rulesVersion: 'm5', results, ...over,
})
const row = (code: string, over: Partial<api.FieldComparisonRow> = {}): api.FieldComparisonRow => ({
  code, group: 'ACCOUNT', priority: 'HIGH', field: code, extracted: `x-${code}`, extractedBasis: 'operator-confirmed', reference: `y-${code}`, normalized: null,
  referenceSource: 'Expected payee entered by the operator', referenceProvenance: 'MOCK', result: 'MATCH', explanation: `why-${code}. Second sentence.`, matchType: null, ...over,
})
const fv = (rows: api.FieldComparisonRow[]): api.FieldValidation => ({ runId: 'r', runNumber: 1, validatedAt: '2026-11-28T06:30:00Z', bankingSource: 'MOCK', reused: false, summary: { total: rows.length, assessed: rows.length, match: 0, mismatch: 0, partialMatch: 0, inconclusive: 0, unavailable: 0 }, rows })

const ALL_PASS = [rule('CHEQUE_SERIES', 'PASS'), rule('ACCOUNT_STATUS', 'PASS'), rule('CHEQUE_DATE', 'PASS'), rule('PAYEE_MATCH', 'PASS'), rule('DUPLICATE', 'PASS'), rule('IFSC_BANK', 'PASS')]
const ROWS = ['DUPLICATE_ACCOUNT', 'DATE_WINDOW_DATASET', 'PAYEE_DATASET', 'CHEQUE_NUMBER', 'CHEQUE_SERIES_DATASET', 'ACCOUNT_STATUS_DATASET', 'ACCOUNT_NUMBER', 'CHEQUE_DATE', 'PAYEE_NAME', 'PAYEE_HISTORICAL', 'DUPLICATE_CHEQUE', 'CHEQUE_NUMBER_HISTORICAL', 'FIGURES_VS_WORDS', 'ACCOUNT_HOLDER_NAME', 'BANK_NAME', 'IFSC'].map((c) => row(c))

const renderIt = (r: api.ValidationRun | null, rows = ROWS) => { get.mockResolvedValue(fv(rows)); return render(<SixRuleCards chequeId="c" token="t" run={r} refreshKey={0} />) }
beforeEach(() => vi.clearAllMocks())

describe('SixRuleCards', () => {
  it('shows exactly the five rule cards in the specified order and none of the eight-field or legacy cards', async () => {
    renderIt(run(ALL_PASS))
    await screen.findByRole('article', { name: TITLES[0] })
    expect(screen.getAllByRole('article').map((a) => a.getAttribute('aria-label'))).toEqual(TITLES)
    for (const gone of [/Account Holder Name/, /Bank Name & IFSC/, /Amount in Figures$/, /IFSC & bank/i]) expect(screen.queryByText(gone)).toBeNull()
  })

  it('uses two columns from desktop  and one column on small screens', async () => {
    renderIt(run(ALL_PASS))
    const list = await screen.findByRole('list', { name: 'Validation checks' })
    expect(list).toHaveClass('grid-cols-1', 'lg:grid-cols-2', 'items-stretch')
    expect(within(list).getAllByRole('article')).toHaveLength(5)
    for (const a of screen.getAllByRole('article')) expect(a).toHaveClass('h-full')
  })

  it('shows each card with name, M5 result badge, extracted value, reference value and a short explanation', async () => {
    renderIt(run(ALL_PASS))
    const series = await screen.findByRole('article', { name: TITLES[0] })
    expect(within(series).getByText('Match')).toHaveClass('text-success')
    expect(within(series).getByText('x-CHEQUE_SERIES_DATASET')).toBeInTheDocument()
    expect(within(screen.getByRole('article', { name: TITLES[2] })).getByText('x-CHEQUE_DATE')).toBeInTheDocument()
  })

  it('shows the cheque series as a match against the supplied dataset, a mismatch that is not "invalid", or not available', async () => {
    const note = ' This is a match against the supplied historical dataset, not verification against a bank-issued cheque series.'
    const cases: [api.ComparisonResult, string, string][] = [
      ['MATCH', 'Match', 'This cheque number is found in the supplied historical dataset (1 record).' + note],
      ['MISMATCH', 'Mismatch', 'This cheque number is not among the cheque numbers of the supplied dataset.' + note + ' It does not mean the cheque is invalid.'],
      ['NOT_AVAILABLE', 'Not available', 'The cheque number is missing or unreadable.'],
    ]
    for (const [result, text, explanation] of cases) {
      const { unmount } = renderIt(run(ALL_PASS), [row('CHEQUE_NUMBER', { extracted: '000123' }), row('CHEQUE_SERIES_DATASET', { result, extracted: '000123', reference: result === 'MATCH' ? '000123' : null, explanation })])
      const card = await screen.findByRole('article', { name: TITLES[0] })
      expect(within(card).getByText(text)).toBeInTheDocument()
      expect(within(card).getAllByText('000123').length).toBeGreaterThan(0) // leading zeros, original OCR text
      expect(within(card).getByText(explanation)).toBeInTheDocument()
      expect(within(card).queryByText(/fraud/i)).toBeNull()
      unmount()
    }
  })

  it('shows the dataset account status: ACTIVE green, INACTIVE amber, CLOSED and BLOCKED red, otherwise Not available grey', async () => {
    const cases: [string | null, api.ComparisonResult, string, string][] = [['ACTIVE', 'MATCH', 'ACTIVE', 'text-success'], ['CLOSED', 'MISMATCH', 'CLOSED', 'text-danger'], ['INACTIVE', 'MISMATCH', 'INACTIVE', 'text-warning'], ['BLOCKED', 'MISMATCH', 'BLOCKED', 'text-danger'], [null, 'NOT_AVAILABLE', 'Not available', 'text-text-secondary']]
    for (const [status, result, badgeText, cls] of cases) {
      const { unmount } = renderIt(run(ALL_PASS), [row('ACCOUNT_NUMBER', { extracted: '911010049001545' }), row('ACCOUNT_STATUS_DATASET', { result, reference: status, extracted: '911010049001545', explanation: status ? `The supplied dataset lists this account as ${status}. Not evidence of fraud.` : 'The dataset gives this account number conflicting statuses (ACTIVE, CLOSED), so no single status can be shown.' })])
      const card = await screen.findByRole('article', { name: TITLES[1] })
      expect(within(card).getAllByText(badgeText)[0]).toHaveClass(cls)
      expect(within(card).getAllByText('911010049001545').length).toBeGreaterThan(0)
      expect(within(card).queryByText(/fraud$/)).toBeNull()
      unmount()
    }
  })

  it('shows the date window as VALID or NOT_VALID from the account-number rule, with the OCR date unchanged', async () => {
    for (const [result, text, cls] of [['MATCH', 'VALID', 'text-success'], ['MISMATCH', 'NOT_VALID', 'text-danger']] as const) {
      const { unmount } = renderIt(run(ALL_PASS), [row('CHEQUE_DATE', { extracted: '2016-01-03' }), row('DATE_WINDOW_DATASET', { result, reference: result === 'MATCH' ? 'Account number found in the supplied dataset' : null, explanation: `${text}: account rule only.` })])
      const card = await screen.findByRole('article', { name: TITLES[2] })
      expect(within(card).getByText(text)).toHaveClass(cls)
      expect(within(card).getByText('2016-01-03')).toBeInTheDocument()
      expect(within(card).getByText(`${text}: account rule only.`)).toBeInTheDocument()
      unmount()
    }
  })

  it('shows the payee as VALID, INVALID or Not available (missing or conflicting), never as fraud or authorization', async () => {
    const cases: [api.ComparisonResult, string, string | null, string][] = [['MATCH', 'VALID', 'Test Payee', 'text-success'], ['MISMATCH', 'INVALID', 'Real Payee', 'text-danger'], ['NOT_AVAILABLE', 'Not available', null, 'text-text-secondary']]
    for (const [result, text, reference, cls] of cases) {
      const { unmount } = renderIt(run(ALL_PASS), [row('PAYEE_NAME', { extracted: 'Test Payee' }), row('PAYEE_DATASET', { result, extracted: 'Test Payee', reference, explanation: 'A historical payee match does not establish beneficiary authorization.' })])
      const card = await screen.findByRole('article', { name: TITLES[3] })
      expect(within(card).getAllByText(text)[0]).toHaveClass(cls)
      expect(within(card).getAllByText('Test Payee').length).toBeGreaterThanOrEqual(1)
      if (reference && reference !== 'Test Payee') expect(within(card).getByText(reference)).toBeInTheDocument(); else if (!reference) expect(within(card).getByText('none')).toBeInTheDocument()
      expect(within(card).queryByText(/confirmed fraud/i)).toBeNull()
      unmount()
    }
  })

  it('shows the duplicate check from previously uploaded cheques: VALID, DUPLICATE (amber, not fraud) or Not available', async () => {
    const note = ' One account can legitimately issue many cheques, so this is not proof of a duplicate cheque or fraud.'
    const cases: [api.ComparisonResult, string, string, string, string][] = [
      ['MATCH', 'VALID', 'text-success', 'no previous cheque with this account number', 'VALID: no previously uploaded cheque has this account number.' + note],
      ['MISMATCH', 'DUPLICATE', 'text-warning', '2 previous cheques with this account number', 'DUPLICATE: 2 previously uploaded cheques have the same account number.' + note],
      ['NOT_AVAILABLE', 'Not available', 'text-text-secondary', '', 'The account number is missing or unreadable.'],
    ]
    for (const [result, text, cls, reference, explanation] of cases) {
      const { unmount } = renderIt(run(ALL_PASS), [row('DUPLICATE_ACCOUNT', { result, extracted: '0630 801551-452', reference: reference || null, explanation })])
      const card = await screen.findByRole('article', { name: TITLES[4] })
      expect(within(card).getByText(text)).toHaveClass(cls)
      expect(within(card).getByText('0630 801551-452')).toBeInTheDocument() // original OCR text
      expect(within(card).getByText(explanation)).toBeInTheDocument()
      expect(within(card).queryByText(/confirmed fraud|rejected|approved/i)).toBeNull()
      unmount()
    }
  })

  it('no longer shows an Amount in Words vs Amount in Figures card', async () => {
    renderIt(run(ALL_PASS))
    await screen.findByRole('article', { name: TITLES[0] })
    expect(screen.queryByRole('article', { name: /Amount/ })).toBeNull()
    expect(screen.getAllByRole('article')).toHaveLength(5)
  })

  it('shows all five as Not run before any validation, without inventing results', async () => {
    renderIt(null, [])
    await screen.findByRole('article', { name: TITLES[0] })
    expect(screen.getAllByRole('article')).toHaveLength(5)
    expect(screen.getAllByText('Not run')).toHaveLength(5)
    expect(screen.queryByText('Passed')).toBeNull()
  })

  it('never shows another cheque’s values after the cheque changes', async () => {
    get.mockImplementation(async (_t, id) => fv([row('CHEQUE_NUMBER', { extracted: `${id}-number` })]))
    const { rerender } = render(<SixRuleCards key="a" chequeId="a" token="t" run={run(ALL_PASS)} refreshKey={0} />)
    await screen.findByText('a-number')
    get.mockImplementation(() => new Promise(() => {}))
    rerender(<SixRuleCards key="b" chequeId="b" token="t" run={run(ALL_PASS)} refreshKey={0} />)
    expect(screen.queryByText('a-number')).toBeNull()
    expect(screen.getByText('Loading validation…')).toBeInTheDocument()
  })

  it('shows a plain error when the stored values cannot be loaded, but still shows the six rule cards', async () => {
    get.mockRejectedValue(new api.ApiError(500, 'Could not load the validation values.'))
    render(<SixRuleCards chequeId="c" token="t" run={run(ALL_PASS)} refreshKey={0} />)
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load the validation values.')
    expect(screen.getAllByRole('article')).toHaveLength(5)
  })
})
