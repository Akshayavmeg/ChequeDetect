import { render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { FieldComparisonTable } from './FieldComparisonTable'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getFieldComparison: vi.fn() }))
const get = vi.mocked(api.getFieldComparison)
const row = (over: Partial<api.FieldComparisonRow>): api.FieldComparisonRow => ({ field: 'F', extracted: 'x', extractedBasis: 'OCR reading (unconfirmed)', reference: 'y', referenceSource: 'Banking reference records (MOCK)', result: 'MATCH', explanation: 'why', ...over })

beforeEach(() => vi.clearAllMocks())

describe('FieldComparisonTable', () => {
  it('shows extracted value, reference, source, result and explanation, with a distinct tone per result', async () => {
    get.mockResolvedValue({ chequeId: 'c', bankingSource: 'MOCK', rows: [
      row({ field: 'Account number', result: 'MATCH', explanation: 'Exactly one account' }),
      row({ field: 'IFSC code', result: 'MISMATCH', extracted: 'AAAA0000001', reference: 'BBBB0000002', explanation: 'A different bank' }),
      row({ field: 'Bank name', result: 'PARTIAL_MATCH' }),
      row({ field: 'Amount (figures)', result: 'NOT_AVAILABLE', reference: null, referenceSource: 'none', explanation: 'No authorized reference amount exists.' }),
    ] })
    render(<FieldComparisonTable chequeId="c" token="t" refreshKey={0} />)
    await screen.findByText('Account number')
    expect(document.querySelectorAll('tbody tr')).toHaveLength(4)
    expect(screen.getByText('Match')).toHaveClass('text-success')
    expect(screen.getByText('Mismatch')).toHaveClass('text-danger')
    expect(screen.getByText('Partial match')).toHaveClass('text-warning')
    expect(screen.getByText('Not available')).toHaveClass('text-text-secondary')
    expect(screen.getByText('BBBB0000002')).toBeInTheDocument()
    expect(screen.getAllByText('OCR reading (unconfirmed)').length).toBeGreaterThan(0) // OCR is never shown as verified
    expect(screen.getByText(/No authorized reference amount exists/)).toBeInTheDocument()
    expect(screen.getByText(/fictional/)).toBeInTheDocument()
  })

  it('shows a plain error when the comparison cannot be loaded', async () => {
    get.mockRejectedValue(new api.ApiError(500, 'Could not load the field comparison.'))
    render(<FieldComparisonTable chequeId="c" token="t" refreshKey={0} />)
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load the field comparison.')
  })
})
