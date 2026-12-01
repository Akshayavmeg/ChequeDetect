import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { Badge } from './Badge'

describe('Badge', () => {
  it('renders the correct label for each decision status', () => {
    render(<Badge status="APPROVED" />)
    expect(screen.getByText('Approved')).toBeInTheDocument()

    render(<Badge status="MANUAL_REVIEW" />)
    expect(screen.getByText('Manual Review')).toBeInTheDocument()

    render(<Badge status="REJECTED" />)
    expect(screen.getByText('Rejected')).toBeInTheDocument()
  })
})
