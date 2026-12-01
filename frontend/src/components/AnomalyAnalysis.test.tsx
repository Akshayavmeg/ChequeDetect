import { render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { FraudFinding, FraudModuleView } from '../lib/api'
import { AnomalyAnalysis } from './AnomalyAnalysis'

// Invented numbers only, shaped exactly like the backend's ANOMALY module output.
const POLICY = { policy: 'anomaly.eligibility.1', sameAccountOnly: true, operatorConfirmedValuesOnly: true, excludes: ['the cheque itself'] }
const SPAN = { baselineOldestConfirmedAt: '2026-01-05T04:30:00Z', baselineNewestConfirmedAt: '2026-03-23T04:30:00Z' }
const mod = (status: FraudModuleView['status'], measurements: Record<string, unknown>, reasonCode: string | null = null): FraudModuleView =>
  ({ module: 'ANOMALY', status, reasonCode, limitations: [], measurements, durationMs: 3, version: 'anomaly.1' })
const finding = (over: Partial<FraudFinding>): FraudFinding =>
  ({ module: 'ANOMALY', tier: 'SUSPICIOUS_INDICATOR', code: 'AMOUNT_HIGH_FOR_ACCOUNT', strength: 'MODERATE', evidence: [], regions: [], references: [], detail: { comparedWith: 'this account’s earlier operator-confirmed amounts (12 eligible records)' }, ...over })

const NORMAL = {
  baselinePolicy: POLICY,
  A1: { detector: 'A1', assessed: true, result: 'WITHIN_NORMAL_RANGE', amount: '1005.00', historyMedian: 1000, historyLowest: 980, historyHighest: 1020, robustDeviation: 0.1, historyCount: 12, ...SPAN },
  A2: { detector: 'A2', assessed: true, result: 'WITHIN_NORMAL_RANGE', amount: '1005.00', recentMedian: 1000, ratioToRecentMedian: 1.01, recentRecordsUsed: 5, ...SPAN },
  A4: { detector: 'A4', assessed: true, result: 'WITHIN_NORMAL_RANGE', windowDays: 7, chequesInWindowIncludingThis: 1, typicalChequesPerWindow: 1, historyCount: 12, ...SPAN },
  A5: { detector: 'A5', assessed: true, result: 'WITHIN_NORMAL_RANGE', because: 'SEEN_BEFORE_FOR_ACCOUNT', historyCount: 12, distinctPayeesSeen: 2, referenceListAvailable: true, referenceListSize: 2, ...SPAN },
}

describe('AnomalyAnalysis', () => {
  it('says plainly that anomaly analysis is switched off, and never reads as a clear result', () => {
    render(<AnomalyAnalysis module={mod('NOT_ASSESSED', {}, 'MODULE_DISABLED')} findings={[]} />)
    expect(screen.getByText(/switched off in this installation, so nothing was assessed. This says nothing either way/)).toBeInTheDocument()
    expect(screen.queryByText(/normal range/)).not.toBeInTheDocument()
    expect(screen.queryAllByRole('listitem')).toHaveLength(0)
  })

  it('explains a module that has no detectors, and a module that failed', () => {
    const { rerender } = render(<AnomalyAnalysis module={mod('NOT_ASSESSED', {}, 'MODULE_NOT_IMPLEMENTED')} findings={[]} />)
    expect(screen.getByText(/has no detectors yet/)).toBeInTheDocument()
    rerender(<AnomalyAnalysis module={mod('ERROR', {}, 'MODULE_ERROR')} findings={[]} />)
    expect(screen.getByText(/could not be evaluated/)).toBeInTheDocument()
  })

  it('shows all four checks as within the normal range, with the comparison context', () => {
    render(<AnomalyAnalysis module={mod('COMPLETED', NORMAL)} findings={[]} />)
    expect(screen.getAllByText('Within this account’s normal range')).toHaveLength(4)
    expect(screen.getByText(/Typical amount for the account: ₹1,000.00 across 12 earlier confirmed amounts \(₹980.00 to ₹1,020.00\)/)).toBeInTheDocument()
    expect(screen.getByText(/Median of the 5 most recently confirmed amounts: ₹1,000.00/)).toBeInTheDocument()
    expect(screen.getByText(/1 cheque\(s\) in 7 days including this one/)).toBeInTheDocument()
    expect(screen.getByText(/The payee appeared on an earlier confirmed cheque of this account/)).toBeInTheDocument()
    expect(screen.getAllByText(/Earlier records were confirmed between 2026-01-05 and 2026-03-23/).length).toBe(4)
    expect(screen.getByText(/Compared only with this account’s own earlier operator-confirmed records/)).toBeInTheDocument()
    expect(screen.queryByText(/Evidence level/)).not.toBeInTheDocument()   // nothing suspicious to rate
  })

  it('distinguishes suspicious indicators from normal results and states their level and what they were compared with', () => {
    const m = {
      ...NORMAL,
      A1: { ...NORMAL.A1, result: 'UNUSUAL', amount: '5000.00', robustDeviation: 26.9 },
      A5: { ...NORMAL.A5, result: 'UNUSUAL', because: undefined },
    }
    const f = [
      finding({ references: [{ type: 'CHEQUE', id: 'r1', matchedOn: 'BASELINE_RECORD' }, { type: 'CHEQUE', id: 'r2', matchedOn: 'BASELINE_RECORD' }] }),
      finding({ code: 'NEW_PAYEE_FOR_ACCOUNT', strength: 'WEAK', detail: { comparedWith: 'payees on this account’s earlier confirmed cheques and its reference payee list' } }),
    ]
    render(<AnomalyAnalysis module={mod('COMPLETED', m)} findings={f} />)
    const a1 = screen.getByRole('listitem', { name: /Amount compared with this account’s history/ })
    expect(within(a1).getByText('Unusual: moderate indicator')).toBeInTheDocument()
    expect(within(a1).getByText(/Compared with: this account’s earlier operator-confirmed amounts \(12 eligible records\)/)).toBeInTheDocument()
    expect(within(a1).getByText(/Evidence level: suspicious indicator. Strength is ordinal and uncalibrated; it is not proof and not a decision/)).toBeInTheDocument()
    expect(within(a1).getByText(/Earlier records compared: 2/)).toBeInTheDocument()
    expect(within(a1).getByText(/a descriptive statistic, not a probability/)).toBeInTheDocument()
    expect(within(screen.getByRole('listitem', { name: /Payee seen before/ })).getByText('Unusual: weak indicator')).toBeInTheDocument()
    expect(screen.getAllByText('Within this account’s normal range')).toHaveLength(2)    // A2 and A4 stay normal
  })

  it('shows inconclusive checks with the reason and the counts, never as normal', () => {
    const m = {
      baselinePolicy: POLICY,
      A1: { detector: 'A1', assessed: false, result: 'INCONCLUSIVE', reason: 'INSUFFICIENT_AMOUNT_HISTORY', historyCount: 3, minimumHistory: 10 },
      A2: { detector: 'A2', assessed: false, result: 'INCONCLUSIVE', reason: 'INSUFFICIENT_RECENT_AMOUNTS', historyCount: 3, requiredRecentRecords: 5 },
      A4: { detector: 'A4', assessed: false, result: 'INCONCLUSIVE', reason: 'CHEQUE_DATE_NOT_CONFIRMED' },
      A5: { detector: 'A5', assessed: false, result: 'INCONCLUSIVE', reason: 'PAYEE_NOT_CONFIRMED' },
    }
    render(<AnomalyAnalysis module={mod('INCONCLUSIVE', m, 'NOTHING_ASSESSABLE')} findings={[]} />)
    expect(screen.getAllByText('Inconclusive')).toHaveLength(4)
    expect(screen.getByText(/Not enough earlier confirmed amounts for this account. \(3 available, 10 needed\)/)).toBeInTheDocument()
    expect(screen.getByText(/The cheque date has not been confirmed by an operator/)).toBeInTheDocument()
    expect(screen.getByText(/The payee has not been confirmed by an operator/)).toBeInTheDocument()
    expect(screen.getAllByText(/This says nothing either way/).length).toBe(4)
    expect(screen.queryByText(/normal range/)).not.toBeInTheDocument()
  })

  it('explains an unresolved account', () => {
    render(<AnomalyAnalysis module={mod('INCONCLUSIVE', {}, 'ACCOUNT_NOT_RESOLVED')} findings={[]} />)
    expect(screen.getByText(/account was not resolved in validation, so no comparison with its history was possible/)).toBeInTheDocument()
    expect(screen.getAllByText('Not assessed')).toHaveLength(4)
  })

  it('never states a conclusion, a probability or a percentage', () => {
    const f = [finding({ strength: 'MODERATE' })]
    const { container } = render(<AnomalyAnalysis module={mod('COMPLETED', { ...NORMAL, A1: { ...NORMAL.A1, result: 'UNUSUAL' } })} findings={f} />)
    const text = container.textContent ?? ''
    expect(text).not.toMatch(/fraud(ulent)? (detected|confirmed|likely)|forged|tampered|guilty|approved|rejected|%/i)
    expect(text).not.toMatch(/probability of|likelihood|confidence score|risk score/i)
  })
})
