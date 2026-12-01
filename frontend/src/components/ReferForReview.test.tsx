import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { ReferForReview } from './ReferForReview'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), openReviewCase: vi.fn() }))
const open = vi.mocked(api.openReviewCase)
beforeEach(() => vi.clearAllMocks())

describe('ReferForReview', () => {
  it('opens a case only on request and says nothing is approved, rejected or paid', async () => {
    open.mockResolvedValue({} as api.ReviewCaseSummary)
    render(<ReferForReview chequeId="c1" token="t" />)
    expect(screen.getByText(/does not approve, reject or pay anything/)).toBeInTheDocument()
    expect(open).not.toHaveBeenCalled()
    await userEvent.click(screen.getByRole('button', { name: 'Refer for manual review' }))
    await waitFor(() => expect(open).toHaveBeenCalledWith('t', 'c1'))
    expect(await screen.findByText(/Referred/)).toBeInTheDocument()
  })
  it('reports an already-open case and other errors', async () => {
    open.mockRejectedValueOnce(new api.ApiError(409, 'This cheque already has an open review case.'))
    render(<ReferForReview chequeId="c1" token="t" />)
    await userEvent.click(screen.getByRole('button', { name: 'Refer for manual review' }))
    expect(await screen.findByText(/Already in the review queue/)).toBeInTheDocument()
  })
  it('shows an error for a failure', async () => {
    open.mockRejectedValueOnce(new api.ApiError(409, 'OCR has not completed for this cheque.'))
    render(<ReferForReview chequeId="c1" token="t" />)
    await userEvent.click(screen.getByRole('button', { name: 'Refer for manual review' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('OCR has not completed')
  })
})
