import { render, screen, within } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { FieldValidationDashboard } from './FieldValidationDashboard'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getFieldValidation: vi.fn() }))
const get = vi.mocked(api.getFieldValidation)

const row = (code: string, over: Partial<api.FieldComparisonRow> = {}): api.FieldComparisonRow => ({
  code, group: 'ACCOUNT', priority: 'CRITICAL', field: code, extracted: `x-${code}`, extractedBasis: 'OCR reading (unconfirmed)', reference: `y-${code}`, normalized: null,
  referenceSource: 'Banking reference records (MOCK)', referenceProvenance: 'MOCK', result: 'MATCH', explanation: `why-${code}`, matchType: null, ...over,
})
const ALL = ['ACCOUNT_HOLDER_NAME', 'ACCOUNT_HOLDER_HISTORICAL', 'ACCOUNT_NUMBER_HISTORICAL', 'ACCOUNT_NUMBER', 'PAYEE_NAME', 'PAYEE_HISTORICAL', 'AMOUNT_FIGURES', 'AMOUNT_FIGURES_HISTORICAL', 'AMOUNT_WORDS',
  'AMOUNT_WORDS_HISTORICAL', 'CHEQUE_DATE', 'CHEQUE_DATE_HISTORICAL', 'CHEQUE_NUMBER', 'CHEQUE_NUMBER_HISTORICAL', 'BANK_NAME', 'IFSC', 'BANK_IFSC_HISTORICAL', 'FIGURES_VS_WORDS',
  'REPEATED_SUBMISSION', 'DUPLICATE_CHEQUE', 'HISTORICAL_REFERENCE']
const validation = (rows: api.FieldComparisonRow[]): api.FieldValidation => ({
  runId: 'r1', runNumber: 1, validatedAt: '2026-11-28T06:30:00Z', bankingSource: 'MOCK', reused: false,
  summary: { total: rows.length, assessed: rows.length, match: rows.length, mismatch: 0, partialMatch: 0, inconclusive: 0, unavailable: 0 }, rows,
})
const TITLES = ['Account Holder Name', 'Account Number', 'Payee Name', 'Amount in Figures', 'Amount in Words', 'Cheque Date', 'Cheque Number', 'Bank Name & IFSC']

beforeEach(() => vi.clearAllMocks())

describe('FieldValidationDashboard (eight cards)', () => {
  it('shows exactly the eight agreed groups in order, and none of the other checks', async () => {
    get.mockResolvedValue(validation(ALL.map((c) => row(c))))
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    await screen.findByRole('article', { name: 'Account Number' })
    const cards = screen.getAllByRole('article')
    expect(cards.map((c) => c.getAttribute('aria-label'))).toEqual(TITLES)
    expect(screen.queryByText(/duplicate/i)).toBeNull() // legacy duplicate / series / status / payee-match cards are not shown
    expect(screen.queryByText(/series|account status|repeated submission|historical reference/i)).toBeNull()
    expect(screen.queryByText('x-REPEATED_SUBMISSION')).toBeNull()
  }, 30000)

  it('puts Bank name and IFSC together in one card, each with its own status', async () => {
    get.mockResolvedValue(validation(ALL.map((c) => row(c, c === 'IFSC' ? { result: 'MISMATCH' } : {}))))
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    const bank = await screen.findByRole('article', { name: 'Bank Name & IFSC' })
    expect(within(bank).getByText('Bank name')).toBeInTheDocument()
    expect(within(bank).getByText('IFSC code')).toBeInTheDocument()
    expect(within(bank).getByText('x-BANK_NAME')).toBeInTheDocument()
    expect(within(bank).getByText('x-IFSC')).toBeInTheDocument()
    expect(within(bank).getAllByText('Match')).toHaveLength(2) // bank name + the historical line
    expect(within(bank).getAllByText('Mismatch')).toHaveLength(1) // IFSC
    expect(screen.queryByRole('article', { name: 'IFSC' })).toBeNull()
  })

  it('every card shows extracted value, reference value, result, evidence source and explanation', async () => {
    get.mockResolvedValue(validation(ALL.map((c) => row(c, c === 'PAYEE_NAME' ? { result: 'PARTIAL_MATCH', referenceSource: 'Permitted payees of the matched account (MOCK)' } : {}))))
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    const payee = await screen.findByRole('article', { name: 'Payee Name' })
    expect(within(payee).getByText('Extracted value')).toBeInTheDocument()
    expect(within(payee).getByText('x-PAYEE_NAME')).toBeInTheDocument()
    expect(within(payee).getByText('Reference value')).toBeInTheDocument()
    expect(within(payee).getByText('y-PAYEE_NAME')).toBeInTheDocument()
    expect(within(payee).getByText('Partial match')).toBeInTheDocument()
    expect(within(payee).getByText('Evidence source')).toBeInTheDocument()
    expect(within(payee).getByText('Permitted payees of the matched account (MOCK)')).toBeInTheDocument()
    expect(within(payee).getByText('why-PAYEE_NAME')).toBeInTheDocument()
    expect(within(payee).getByText('OCR reading (unconfirmed)')).toBeInTheDocument() // never shown as verified
  })

  it('uses the status colours and does not fabricate a reference when there is none', async () => {
    const over: Record<string, Partial<api.FieldComparisonRow>> = {
      ACCOUNT_NUMBER_HISTORICAL: { result: 'MISMATCH' },
      PAYEE_NAME: { result: 'NOT_AVAILABLE', reference: null, referenceProvenance: 'NONE', referenceSource: 'Expected / permitted payee', extracted: null },
      CHEQUE_DATE: { result: 'INCONCLUSIVE' },
    }
    get.mockResolvedValue(validation(ALL.map((c) => row(c, over[c] ?? {}))))
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    const account = await screen.findByRole('article', { name: 'Account Number' })
    expect(within(account).getByText('Mismatch')).toHaveClass('text-danger')
    expect(within(screen.getByRole('article', { name: 'Cheque Date' })).getByText('Inconclusive')).toHaveClass('text-secondary')
    const payee = screen.getByRole('article', { name: 'Payee Name' })
    expect(within(payee).getByText('Not available')).toHaveClass('text-text-secondary')
    expect(within(payee).getByText('none')).toBeInTheDocument()
    expect(within(payee).getByText('not read')).toBeInTheDocument()
    expect(within(payee).getByText('No reference available')).toBeInTheDocument()
    expect(within(screen.getByRole('article', { name: 'Cheque Number' })).getAllByText('Match')[0]).toHaveClass('text-success')
  })

  it('shows the Account Number bare: the status and the two values only, with no source line and no explanation', async () => {
    const src = 'IDRBT Cheque Image Dataset :: Cheque 309061.tif | Development; Cheque 309070.tif | Sealed Test; +85 more; splits=Development 64, Sealed Test 23'
    const over: Record<string, Partial<api.FieldComparisonRow>> = {
      ACCOUNT_NUMBER_HISTORICAL: { extracted: '911010049001545', reference: '911010049001545', referenceSource: src, referenceProvenance: 'VISUAL_TRANSCRIPTION', result: 'MATCH',
        explanation: 'Exact account number found in the IDRBT historical cheque dataset: 87 cheques (64 development, 23 sealed test). A very long explanation.' },
      ACCOUNT_NUMBER: { extracted: '911010049001545', reference: null, referenceSource: 'Banking reference records (MOCK)', referenceProvenance: 'MOCK', result: 'NOT_AVAILABLE', explanation: 'Long mock banking explanation.' },
    }
    get.mockResolvedValue(validation(ALL.map((c) => row(c, over[c] ?? {}))))
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    const card = await screen.findByRole('article', { name: 'Account Number' })
    expect(within(card).getByText('Match')).toHaveClass('text-success')
    expect(within(card).getAllByText(/^(Match|Mismatch|Partial match|Inconclusive|Not available|Not assessed|Not run)$/)).toHaveLength(1)
    expect(within(card).getByText('Extracted value')).toBeInTheDocument()
    expect(within(card).getByText('Reference value')).toBeInTheDocument()
    expect(within(card).getAllByText('911010049001545')).toHaveLength(2) // extracted once, reference once
    expect(card.querySelector('[data-historical]')).toBeNull() // no extra historical line: the card IS the historical comparison
    for (const gone of [/Evidence source/, /IDRBT/, /Exact account number found/, /historical/i, /Cheque 309061/, /\+85 more/, /Development 64/, /Sealed/, /Visual transcription/, /Banking verification/, /MOCK/, /very long explanation/, /Long mock banking/]) {
      expect(within(card).queryByText(gone)).toBeNull()
    }
  })

  it('shows the Account Number as Not available with the same bare layout when nothing matched', async () => {
    const over: Record<string, Partial<api.FieldComparisonRow>> = { ACCOUNT_NUMBER_HISTORICAL: { reference: null, referenceProvenance: 'NONE', result: 'NOT_AVAILABLE' } }
    get.mockResolvedValue(validation(ALL.map((c) => row(c, over[c] ?? {}))))
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    const card = await screen.findByRole('article', { name: 'Account Number' })
    expect(within(card).getByText('Not available')).toHaveClass('text-text-secondary')
    expect(within(card).getByText('none')).toBeInTheDocument()
    expect(within(card).queryByText(/Evidence source/)).toBeNull()
  })

  it('shows Not run for the Account Number card when a stored result has no account comparison yet', async () => {
    get.mockResolvedValue(validation(ALL.filter((c) => c !== 'ACCOUNT_NUMBER_HISTORICAL').map((c) => row(c))))
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    const card = await screen.findByRole('article', { name: 'Account Number' })
    expect(within(card).getByText('Not run')).toBeInTheDocument()
  })

  it('gives every other card one compact historical line with its own status, and keeps it apart from the main check', async () => {
    const over: Record<string, Partial<api.FieldComparisonRow>> = {
      PAYEE_NAME: { result: 'NOT_AVAILABLE', reference: null, explanation: 'No authorized expected or permitted payee exists. Long second sentence.' },
      PAYEE_HISTORICAL: { result: 'MATCH', explanation: 'This payee name appears on 2 historical cheques. This is a historical match only, not an authorization.', referenceSource: 'IDRBT Cheque Image Dataset :: P1.tif | Development; P2.tif | Development; splits=Development 2' },
      CHEQUE_NUMBER_HISTORICAL: { result: 'MISMATCH', matchType: 'DUPLICATE_CANDIDATE', explanation: 'Duplicate candidate: 1 historical cheque with the same account and cheque number. It is not proof of fraud.' },
      AMOUNT_FIGURES_HISTORICAL: { result: 'NOT_AVAILABLE', referenceSource: 'IDRBT Cheque Image Dataset', explanation: 'No historical record of this cheque reference.' },
      CHEQUE_DATE_HISTORICAL: { result: 'MATCH', referenceSource: 'IDRBT Cheque Image Dataset :: D1.tif | Sealed Test; splits=Sealed Test 1', explanation: 'Same date as the historical record of this cheque.' },
    }
    get.mockResolvedValue(validation(ALL.map((c) => row(c, over[c] ?? {}))))
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    const payee = await screen.findByRole('article', { name: 'Payee Name' })
    expect(within(payee).getAllByText('Historical dataset')).toHaveLength(1)
    expect(within(payee).getByText('Not available')).toBeInTheDocument() // the main check: authorization
    expect(within(payee).getByText('Match')).toBeInTheDocument() // the historical line
    expect(within(payee).getByText('No authorized expected or permitted payee exists.')).toBeInTheDocument() // first sentence only
    expect(within(payee).queryByText(/Long second sentence/)).toBeNull()
    expect(within(payee).getByText('This payee name appears on 2 historical cheques.')).toBeInTheDocument()
    expect(within(payee).queryByText(/P1\.tif|P2\.tif/)).toBeNull() // no filename lists
    const dup = screen.getByRole('article', { name: 'Cheque Number' })
    expect(within(dup).getByText('Mismatch')).toHaveClass('text-danger')
    expect(within(dup).getByText('Duplicate candidate: 1 historical cheque with the same account and cheque number.')).toBeInTheDocument()
    expect(within(screen.getByRole('article', { name: 'Cheque Date' })).getByText('Includes sealed-test records (disclosed).')).toBeInTheDocument()
    expect(within(payee).queryByText(/sealed-test/)).toBeNull() // only when sealed records are involved
    expect(screen.getAllByText('Historical dataset')).toHaveLength(7) // every card except the Account Number card
  })

  it('shows the Bank Name & IFSC card with its two checks and one historical line for the pair', async () => {
    const over: Record<string, Partial<api.FieldComparisonRow>> = { BANK_IFSC_HISTORICAL: { result: 'MISMATCH', explanation: 'This IFSC appears in the historical dataset with a different bank name.' } }
    get.mockResolvedValue(validation(ALL.map((c) => row(c, over[c] ?? {}))))
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    const bank = await screen.findByRole('article', { name: 'Bank Name & IFSC' })
    expect(within(bank).getByText('Bank name')).toBeInTheDocument()
    expect(within(bank).getByText('IFSC code')).toBeInTheDocument()
    expect(within(bank).getAllByText('Historical dataset')).toHaveLength(1)
    expect(within(bank).getByText('This IFSC appears in the historical dataset with a different bank name.')).toBeInTheDocument()
  })

  it('shows how the words compare with the figures inside the Amount in Words card', async () => {
    get.mockResolvedValue(validation(ALL.map((c) => row(c, c === 'FIGURES_VS_WORDS' ? { result: 'MISMATCH', explanation: 'The words state 35000 but the figures state 25000.' } : {}))))
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    const words = await screen.findByRole('article', { name: 'Amount in Words' })
    expect(within(words).getByText('Compared with the amount in figures')).toBeInTheDocument()
    expect(within(words).getByText('The words state 35000 but the figures state 25000.')).toBeInTheDocument()
    expect(screen.getAllByText('Compared with the amount in figures')).toHaveLength(1)
  })

  it('still shows the eight cards, marked Not run, when no validation exists - without inventing values', async () => {
    get.mockResolvedValue(null)
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    expect(await screen.findByText(/has not been run for this cheque yet/)).toBeInTheDocument()
    expect(screen.getAllByRole('article')).toHaveLength(8)
    for (const card of screen.getAllByRole('article')) expect(within(card).getAllByText('Not run').length).toBeGreaterThan(0)
    expect(screen.queryByText('Extracted value')).toBeNull()
  })

  it('arranges the cards in one column, and two columns from the desktop breakpoint', async () => {
    get.mockResolvedValue(validation(ALL.map((c) => row(c))))
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    const list = await screen.findByRole('list', { name: 'Validation fields' })
    expect(list).toHaveClass('grid-cols-1', 'lg:grid-cols-2', 'items-stretch')
    expect(list.className.split(/\s+/).filter((c) => /^(max-w|w-\[|w-\d)/.test(c))).toEqual([]) // no narrow fixed width
    for (const card of screen.getAllByRole('article')) expect(card).toHaveClass('h-full') // consistent height within a row
  })

  it('never shows another cheque’s values after the cheque changes', async () => {
    get.mockImplementation(async (_t, id) => validation(ALL.map((c) => row(c, { extracted: `${id}-value` }))))
    const { rerender } = render(<FieldValidationDashboard key="a" chequeId="a" token="t" refreshKey={0} />)
    await screen.findAllByText('a-value')
    let release: (v: api.FieldValidation) => void = () => {}
    get.mockImplementation(() => new Promise<api.FieldValidation>((r) => { release = r }))
    rerender(<FieldValidationDashboard key="b" chequeId="b" token="t" refreshKey={0} />)
    expect(screen.queryByText('a-value')).toBeNull() // b is still loading: a's data is gone, not shown
    expect(screen.getByText('Loading validation…')).toBeInTheDocument()
    release(validation(ALL.map((c) => row(c, { extracted: 'b-value' }))))
    expect((await screen.findAllByText('b-value')).length).toBeGreaterThan(0)
    expect(screen.queryByText('a-value')).toBeNull()
  })

  it('shows a plain error when the validation cannot be loaded', async () => {
    get.mockRejectedValue(new api.ApiError(500, 'Could not load the field validation.'))
    render(<FieldValidationDashboard chequeId="c" token="t" refreshKey={0} />)
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load the field validation.')
  })
})
