import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { ConfirmationSection } from './ConfirmationSection'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getConfirmations: vi.fn(), putConfirmation: vi.fn() }))
const getConfirmations = vi.mocked(api.getConfirmations)
const putConfirmation = vi.mocked(api.putConfirmation)

// invented, generic values (component-level only; the real-API round trip lives in the backend integration test)
const OCR: Record<string, string | null> = {
  ACCOUNT_NUMBER: '999900000001',
  AMOUNT: '1500',
  AMOUNT_WORDS: 'One thousand five hundred only',
  BANK_NAME: 'AXIS BANK',
  CHEQUE_DATE: null,
  CHEQUE_NUMBER: '000123',
  IFSC: 'UTIB0001234',
  PAYEE_NAME: 'Test Payee Alpha',
}
const LABEL: Record<string, string> = {
  ACCOUNT_NUMBER: 'Account number',
  AMOUNT: 'Amount (numeric, ₹ assumed)',
  AMOUNT_WORDS: 'Amount in words',
  BANK_NAME: 'Bank name',
  CHEQUE_DATE: 'Cheque date',
  CHEQUE_NUMBER: 'Cheque number',
  IFSC: 'IFSC code',
  PAYEE_NAME: 'Payee name',
}
const field = (f: api.ConfirmFieldName, ocrValue: string | null, over: Partial<api.ConfirmationFieldState> = {}): api.ConfirmationFieldState => ({
  field: f,
  ocr: f === 'EXPECTED_PAYEE' ? null : { value: ocrValue, confidence: ocrValue ? 0.81 : null, status: ocrValue ? 'DETECTED' : 'NOT_FOUND', verification: 'UNVERIFIED_HEURISTIC' },
  current: null,
  suggestion: null,
  ...over,
})
const all = (): api.ConfirmationFieldState[] => [
  ...Object.entries(OCR).map(([k, v]) => field(k as api.ConfirmFieldName, v)),
  field('EXPECTED_PAYEE', null),
]
const current = (version: number, status: api.ConfirmationStatusName, value: string | null): api.ConfirmationFieldState['current'] => ({ version, status, value, confirmedBy: 'operator.demo', confirmedAt: '2026-11-28T10:00:00Z' })

const renderIt = (canWrite = true, onChanged = vi.fn()) => render(<ConfirmationSection chequeId="c1" token="t" canWrite={canWrite} onChanged={onChanged} />)

beforeEach(() => {
  vi.clearAllMocks()
  getConfirmations.mockResolvedValue({ chequeId: 'c1', fields: all() })
})

describe('ConfirmationSection', () => {
  it('shows all eight extracted fields, each with its original OCR value, confidence and an editable input', async () => {
    renderIt()
    await screen.findByText('Test Payee Alpha')
    for (const [k, label] of Object.entries(LABEL)) {
      expect(screen.getByLabelText(`${label} value`)).toBeInTheDocument()
      const v = OCR[k]
      if (v) expect(screen.getAllByText(k === 'AMOUNT' ? `₹${v}` : v).length).toBeGreaterThan(0)
    }
    expect(screen.getAllByText(/81%, unverified/, { selector: 'p' })).toHaveLength(7) // 7 of 8 were read; the date was not
    expect(screen.getAllByText(/nothing read/)).toHaveLength(1)
    expect(screen.getAllByText('Unconfirmed')).toHaveLength(9) // 8 + expected payee
  })

  it('keeps Expected payee separate from the extracted Payee name', async () => {
    renderIt()
    await screen.findByText('Test Payee Alpha')
    expect(screen.getByText('Expected payee (optional)')).toBeInTheDocument()
    expect(screen.getByLabelText('Expected payee (optional) value')).toHaveValue('')
    expect(screen.getByLabelText('Payee name value')).toHaveValue('Test Payee Alpha')
    expect(screen.queryByRole('button', { name: 'Confirm Expected payee (optional) as read' })).not.toBeInTheDocument()
  })

  it.each(Object.keys(LABEL))('edits and saves %s on its own, sending the version the operator saw', async (k) => {
    putConfirmation.mockResolvedValue(field(k as api.ConfirmFieldName, OCR[k]))
    renderIt()
    await screen.findByText('Test Payee Alpha')
    const input = screen.getByLabelText(`${LABEL[k]} value`)
    await userEvent.clear(input)
    await userEvent.type(input, 'X1')
    for (const other of Object.keys(LABEL).filter((o) => o !== k)) {
      expect(screen.getByLabelText(`${LABEL[other]} value`)).toHaveValue(OCR[other] ?? '') // other drafts untouched
    }
    await userEvent.click(screen.getByRole('button', { name: `Save correction for ${LABEL[k]}` }))
    expect(putConfirmation).toHaveBeenCalledOnce()
    expect(putConfirmation).toHaveBeenCalledWith('t', 'c1', k, { action: 'CORRECT', value: 'X1', expectedVersion: 0 })
    expect(await screen.findByText('Correction saved.')).toBeInTheDocument()
  })

  it('confirms an OCR reading as read, sending no value; unavailable when nothing was read', async () => {
    putConfirmation.mockResolvedValue(field('PAYEE_NAME', 'Test Payee Alpha'))
    const onChanged = vi.fn()
    renderIt(true, onChanged)
    await userEvent.click(await screen.findByRole('button', { name: 'Confirm Payee name as read' }))
    expect(putConfirmation).toHaveBeenCalledWith('t', 'c1', 'PAYEE_NAME', { action: 'CONFIRM_AS_READ', value: undefined, expectedVersion: 0 })
    await waitFor(() => expect(onChanged).toHaveBeenCalledOnce())
    expect(screen.queryByRole('button', { name: 'Confirm Cheque date as read' })).not.toBeInTheDocument()
  })

  it.each(Object.keys(LABEL))('marks %s as cannot read', async (k) => {
    putConfirmation.mockResolvedValue(field(k as api.ConfirmFieldName, null))
    renderIt()
    await userEvent.click(await screen.findByRole('button', { name: `${LABEL[k]}: cannot read` }))
    expect(putConfirmation).toHaveBeenCalledWith('t', 'c1', k, { action: 'MARK_UNREADABLE', value: undefined, expectedVersion: 0 })
  })

  it('shows original and corrected values side by side; the next action uses the new version', async () => {
    getConfirmations.mockResolvedValue({ chequeId: 'c1', fields: [field('IFSC', 'UTIB0001234', { current: current(2, 'CORRECTED', 'UTIB0005678') })] })
    putConfirmation.mockResolvedValue(field('IFSC', 'UTIB0001234'))
    renderIt()
    expect(await screen.findByText('Corrected')).toBeInTheDocument()
    expect(screen.getByText('UTIB0001234')).toBeInTheDocument() // original OCR, unchanged
    expect(screen.getByText('UTIB0005678')).toBeInTheDocument() // operator value
    expect(screen.getByLabelText('IFSC code value')).toHaveValue('UTIB0005678')
    await userEvent.click(screen.getByRole('button', { name: 'Confirm IFSC code as read' }))
    expect(putConfirmation.mock.calls[0][3].expectedVersion).toBe(2)
  })

  it('offers a masked account suggestion that is only used after an explicit click', async () => {
    getConfirmations.mockResolvedValue({ chequeId: 'c1', fields: [field('ACCOUNT_NUMBER', '999900000001', { suggestion: { maskedAccount: '********0001' } })] })
    putConfirmation.mockResolvedValue(field('ACCOUNT_NUMBER', '999900000001'))
    renderIt()
    expect(await screen.findByText(/ending 0001\. It is not used until you confirm it/)).toBeInTheDocument()
    expect(screen.queryByText(/\*{8}0001/)).not.toBeInTheDocument()
    expect(putConfirmation).not.toHaveBeenCalled()
    await userEvent.click(screen.getByRole('button', { name: 'Use this' }))
    expect(putConfirmation).toHaveBeenCalledWith('t', 'c1', 'ACCOUNT_NUMBER', { action: 'CONFIRM_AS_READ', value: undefined, expectedVersion: 0 })
  })

  it('reloads and explains a version conflict on that field', async () => {
    putConfirmation.mockRejectedValue(new api.ApiError(409, 'This field was changed by someone else. Reload and try again.'))
    renderIt()
    await userEvent.click(await screen.findByRole('button', { name: 'Confirm Payee name as read' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('changed by someone else')
    expect(getConfirmations).toHaveBeenCalledTimes(2)
  })

  it('shows the server\'s specific validation message next to the field, without echoing the value', async () => {
    putConfirmation.mockRejectedValue(new api.ApiError(400, 'IFSC must be 11 characters: 4 letters, the digit 0, then 6 letters or digits.'))
    renderIt()
    const input = await screen.findByLabelText('IFSC code value')
    await userEvent.clear(input)
    await userEvent.type(input, 'bad')
    await userEvent.click(screen.getByRole('button', { name: 'Save correction for IFSC code' }))
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('IFSC must be 11 characters')
    expect(alert).not.toHaveTextContent('bad')
    expect(screen.getByLabelText('IFSC code value')).toHaveValue('bad') // the draft is kept for fixing
  })

  it('is read-only for reviewers: no inputs and no buttons', async () => {
    renderIt(false)
    await screen.findByText('Test Payee Alpha')
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument()
    expect(screen.getByText(/view-only access/)).toBeInTheDocument()
    expect(within(screen.getByRole('region', { name: 'Confirm extracted values' })).getAllByRole('listitem').length).toBe(9)
  })

  it('shows an error when the confirmations cannot be loaded', async () => {
    getConfirmations.mockRejectedValue(new api.ApiError(500, 'Could not load the confirmations.'))
    renderIt()
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load the confirmations.')
  })
})
