import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { FieldDetectionPanel } from './FieldDetectionPanel'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getFieldDetection: vi.fn(), runFieldDetection: vi.fn(), confirmFieldAbsence: vi.fn(), revokeFieldAbsence: vi.fn() }))
const get = vi.mocked(api.getFieldDetection), confirm = vi.mocked(api.confirmFieldAbsence)
const st = (fieldClass: string, state: api.FieldClassState['state']): api.FieldClassState => ({ fieldClass, state, detections: 0, bestScore: null, absenceConfirmedBy: null, absenceConfirmedAt: null, absenceNote: null, conflict: false })
const run = (status: api.FieldDetectionRun['status'], states: api.FieldClassState[] = []): api.FieldDetectionRun => ({ chequeId: 'c1', status, runId: null, errorCode: null, result: null, states, notice: 'Experimental.' })
beforeEach(() => vi.clearAllMocks())

describe('FieldDetectionPanel', () => {
  it('renders nothing while the feature is off', async () => {
    get.mockResolvedValue(run('DISABLED')); const { container } = render(<FieldDetectionPanel chequeId="c1" token="t" canWrite />)
    await waitFor(() => expect(get).toHaveBeenCalled()); expect(container).toBeEmptyDOMElement()
  })
  it('shows not-detected as needs review and lets an operator confirm absence only with a reason', async () => {
    get.mockResolvedValue(run('COMPLETED', [st('date', 'DETECTED'), st('amount_words', 'NOT_DETECTED_NEEDS_REVIEW')])); confirm.mockResolvedValue(run('COMPLETED', [st('amount_words', 'FIELD_ABSENT_CONFIRMED')]))
    render(<FieldDetectionPanel chequeId="c1" token="t" canWrite />)
    expect(await screen.findByText(/amount_words: Not detected: needs review \(NOT proof/)).toBeInTheDocument()
    expect(screen.getAllByRole('button', { name: 'Confirm absent' })).toHaveLength(1) // only for the undetected field
    await userEvent.click(screen.getByRole('button', { name: 'Confirm absent' }))
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled()
    await userEvent.type(screen.getByLabelText('Reason for amount_words'), 'no words line on this layout')
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))
    await waitFor(() => expect(confirm).toHaveBeenCalledWith('t', 'c1', 'amount_words', 'no words line on this layout'))
    expect(await screen.findByText(/Absence confirmed by an operator/)).toBeInTheDocument()
  })
  it('offers no write actions to a reader', async () => {
    get.mockResolvedValue(run('COMPLETED', [st('payee', 'NOT_DETECTED_NEEDS_REVIEW')]))
    render(<FieldDetectionPanel chequeId="c1" token="t" canWrite={false} />)
    await screen.findByText(/payee: Not detected/); expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })
})
