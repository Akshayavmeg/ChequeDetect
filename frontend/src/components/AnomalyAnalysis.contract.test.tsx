import { render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { FraudFinding, FraudModuleView } from '../lib/api'
import live from './fixtures/anomaly-live-run.json'
import { AnomalyAnalysis } from './AnomalyAnalysis'

// Captured from a real run through nginx -> Spring Boot -> PostgreSQL (throwaway instance, ANOMALY enabled there only), on generic numeric-noise
// uploads and invented confirmed values. It proves the component reads the backend's actual output, not just hand-written test data.
const modules = live.modules as unknown as FraudModuleView[]
const findings = live.findings as unknown as FraudFinding[]
const anomaly = modules.find((m) => m.module === 'ANOMALY')!

describe('AnomalyAnalysis against real backend output', () => {
  it('renders the module as returned by the backend', () => {
    render(<AnomalyAnalysis module={anomaly} findings={findings} />)
    const a1 = screen.getByRole('listitem', { name: /Amount compared with this account’s history/ })
    expect(within(a1).getByText('Unusual: moderate indicator')).toBeInTheDocument()
    expect(within(a1).getByText(/Typical amount for the account: ₹1,000.00 across 12 earlier confirmed amounts/)).toBeInTheDocument()
    expect(within(a1).getByText(/Earlier records compared: 5/)).toBeInTheDocument()
    expect(within(screen.getByRole('listitem', { name: /Change from recent amounts/ })).getByText('Unusual: moderate indicator')).toBeInTheDocument()
    expect(within(screen.getByRole('listitem', { name: /Payee seen before/ })).getByText('Unusual: weak indicator')).toBeInTheDocument()
    expect(within(screen.getByRole('listitem', { name: /Cheque frequency/ })).getByText('Within this account’s normal range')).toBeInTheDocument()
  })

  it('the real output contains no account number, payee name, probability, score or decision', () => {
    const text = JSON.stringify(live).toLowerCase()
    expect(text).not.toMatch(/9999000000|payee one|brand new|"probability|"score|"verdict|"decision|"confidence|approved|rejected/)
    expect(findings.every((f) => f.tier === 'SUSPICIOUS_INDICATOR' && (f.strength === 'WEAK' || f.strength === 'MODERATE'))).toBe(true)
  })
})
