import { render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { ReferralStatus } from './ReferralStatus'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getFraudReferral: vi.fn() }))
const getReferral = vi.mocked(api.getFraudReferral)
beforeEach(() => vi.clearAllMocks())

describe('ReferralStatus (the only fraud-related view an operator gets)', () => {
  it.each([
    ['NOT_ANALYSED', 'Not yet analysed'],
    ['IN_PROGRESS', 'Analysis in progress'],
    ['ANALYSED', 'Analysed'],
    ['REFERRED_FOR_REVIEW', 'Referred for review'],
  ] as const)('shows a neutral label for %s', async (status, label) => {
    getReferral.mockResolvedValue({ chequeId: 'c1', status })
    render(<ReferralStatus chequeId="c1" token="t" />)
    expect(await screen.findByText(label)).toBeInTheDocument()
    expect(document.body.textContent).not.toMatch(/indicator|fraud|signature|tamper|duplicate|burst|suspicious/i)
  })

  it('renders nothing when the status cannot be loaded', async () => {
    getReferral.mockRejectedValue(new api.ApiError(500, 'x'))
    const { container } = render(<ReferralStatus chequeId="c1" token="t" />)
    await waitFor(() => expect(getReferral).toHaveBeenCalled())
    expect(container).toBeEmptyDOMElement()
  })
})
