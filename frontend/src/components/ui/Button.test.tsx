import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { Button } from './Button'

describe('Button', () => {
  it('renders its label', () => {
    render(<Button>Sign in</Button>)
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeInTheDocument()
  })

  it('disables the button while loading', () => {
    render(<Button loading>Sign in</Button>)
    expect(screen.getByRole('button')).toBeDisabled()
  })
})
