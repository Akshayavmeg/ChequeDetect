import type { FraudFinding, FraudModuleView } from '../lib/api'

/**
 * M7: the "Amount and transaction anomalies" module, shown inside the evidence panel (ADMIN and REVIEWER only; the backend refuses everyone else).
 * It explains each of the four checks, what it was compared with and how strong the signal is. Every statement is descriptive: "unusual" never means
 * wrong, nothing here is a probability, a score or a decision, and "not assessed" is never shown as "clear".
 */

type Measure = Record<string, unknown>
const asMeasure = (v: unknown): Measure | null => (v && typeof v === 'object' && !Array.isArray(v) ? (v as Measure) : null)
const num = (v: unknown): number | null => (typeof v === 'number' ? v : null)
const rupees = (v: unknown) => {
  const n = typeof v === 'string' ? Number(v) : num(v)
  return n == null || Number.isNaN(n) ? 'n/a' : `₹${n.toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`
}
const day = (v: unknown) => (typeof v === 'string' ? v.slice(0, 10) : null)

const CHECKS: { id: 'A1' | 'A2' | 'A4' | 'A5'; title: string; question: string; indicatorCodes: string[] }[] = [
  { id: 'A1', title: 'Amount compared with this account’s history', question: 'Is the confirmed amount unusually high or low for this account?', indicatorCodes: ['AMOUNT_HIGH_FOR_ACCOUNT', 'AMOUNT_LOW_FOR_ACCOUNT'] },
  { id: 'A2', title: 'Change from recent amounts', question: 'Is the confirmed amount much larger or smaller than the account’s most recent amounts?', indicatorCodes: ['AMOUNT_STEP_CHANGE'] },
  { id: 'A4', title: 'Cheque frequency', question: 'Are more cheques than usual dated within one short window?', indicatorCodes: ['CHEQUE_FREQUENCY_BURST'] },
  { id: 'A5', title: 'Payee seen before', question: 'Has this confirmed payee appeared on the account before?', indicatorCodes: ['NEW_PAYEE_FOR_ACCOUNT'] },
]

const REASONS: Record<string, string> = {
  AMOUNT_NOT_CONFIRMED: 'The amount has not been confirmed by an operator.',
  CHEQUE_DATE_NOT_CONFIRMED: 'The cheque date has not been confirmed by an operator.',
  PAYEE_NOT_CONFIRMED: 'The payee has not been confirmed by an operator.',
  INSUFFICIENT_AMOUNT_HISTORY: 'Not enough earlier confirmed amounts for this account.',
  INSUFFICIENT_RECENT_AMOUNTS: 'Not enough recent confirmed amounts for this account.',
  INSUFFICIENT_DATE_HISTORY: 'Not enough earlier confirmed cheque dates for this account.',
  INSUFFICIENT_PAYEE_HISTORY: 'Not enough earlier confirmed payees for this account.',
}

const OFF_MESSAGE: Record<string, string> = {
  MODULE_DISABLED: 'Anomaly analysis is switched off in this installation, so nothing was assessed. This says nothing either way.',
  MODULE_NOT_IMPLEMENTED: 'Anomaly analysis has no detectors yet, so nothing was assessed. This says nothing either way.',
}

function context(id: string, m: Measure): string[] {
  const lines: string[] = []
  const n = num(m.historyCount)
  if (id === 'A1') {
    if (m.amount != null) lines.push(`This cheque: ${rupees(m.amount)}. Typical amount for the account: ${rupees(m.historyMedian)} across ${n} earlier confirmed amounts (${rupees(m.historyLowest)} to ${rupees(m.historyHighest)}).`)
    if (num(m.robustDeviation) != null) lines.push(`Distance from typical: ${m.robustDeviation} spreads (a descriptive statistic, not a probability).`)
  } else if (id === 'A2') {
    if (m.amount != null) lines.push(`This cheque: ${rupees(m.amount)}. Median of the ${m.recentRecordsUsed} most recently confirmed amounts: ${rupees(m.recentMedian)} (ratio ${m.ratioToRecentMedian}).`)
  } else if (id === 'A4') {
    if (num(m.chequesInWindowIncludingThis) != null)
      lines.push(`${m.chequesInWindowIncludingThis} cheque(s) in ${m.windowDays} days including this one. Typical for the account: ${m.typicalChequesPerWindow} (from ${n} earlier dated records).`)
  } else if (id === 'A5') {
    if (n != null) lines.push(`${n} earlier confirmed payee record(s), ${m.distinctPayeesSeen ?? 0} different payee(s) seen. Reference payee list ${m.referenceListAvailable ? `available (${m.referenceListSize} listed)` : 'not available'}.`)
    if (m.because === 'KNOWN_FROM_REFERENCE_LIST') lines.push('The payee is on the account’s reference payee list.')
    if (m.because === 'SEEN_BEFORE_FOR_ACCOUNT') lines.push('The payee appeared on an earlier confirmed cheque of this account.')
  }
  const from = day(m.baselineOldestConfirmedAt)
  const to = day(m.baselineNewestConfirmedAt)
  if (from && to) lines.push(`Earlier records were confirmed between ${from} and ${to}.`)
  return lines
}

export function AnomalyAnalysis({ module: mod, findings }: { module: FraudModuleView; findings: FraudFinding[] }) {
  const mine = findings.filter((f) => f.module === 'ANOMALY')
  const policy = asMeasure(mod.measurements.baselinePolicy)
  const off = mod.status === 'NOT_ASSESSED' || mod.status === 'ERROR'

  return (
    <section aria-label="Amount and transaction anomalies" className="cd-panel">
      <h3 className="text-base font-semibold text-text-primary">Amount and transaction anomalies</h3>

      {off ? (
        <p className="rounded-md bg-surface-subtle px-4 py-3 text-sm text-text-secondary">
          {mod.status === 'ERROR' ? 'This check could not be evaluated.' : OFF_MESSAGE[mod.reasonCode ?? ''] ?? 'Anomaly analysis was not assessed.'}
        </p>
      ) : (
        <>
          <p className="text-xs text-text-secondary">
            Compared only with this account’s own earlier operator-confirmed records. No OCR reading, no other account and no bank history is used.
            {policy ? ' Exact duplicate copies, cheques with a critical validation failure and records confirmed later are left out.' : ''} Unusual does not mean wrong, and these checks have not
            been evaluated against labelled data.
          </p>
          {mod.status === 'INCONCLUSIVE' && mod.reasonCode === 'ACCOUNT_NOT_RESOLVED' && (
            <p className="rounded-md bg-surface-subtle px-4 py-3 text-sm text-text-secondary">
              The account was not resolved in validation, so no comparison with its history was possible. This says nothing either way.
            </p>
          )}
          <ul className="divide-y divide-border rounded-md border border-border">
            {CHECKS.map((c) => {
              const m = asMeasure(mod.measurements[c.id])
              const indicator = mine.find((f) => f.tier === 'SUSPICIOUS_INDICATOR' && c.indicatorCodes.includes(f.code))
              const inconclusive = m && m.assessed === false
              let state: string
              let tone: string
              if (!m) { state = 'Not assessed'; tone = 'bg-surface-subtle text-text-secondary' }
              else if (indicator) { state = `Unusual: ${indicator.strength?.toLowerCase()} indicator`; tone = 'bg-accent-light text-secondary' }
              else if (inconclusive) { state = 'Inconclusive'; tone = 'bg-surface-subtle text-text-secondary' }
              else { state = 'Within this account’s normal range'; tone = 'bg-surface-subtle text-text-primary' }
              const ctx = m && !inconclusive ? context(c.id, m) : []
              const refs = indicator?.references ?? []
              return (
                <li key={c.id} aria-label={`${c.title}: ${state}`} className="space-y-1 px-4 py-3 text-sm">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="font-medium">{c.title}</span>
                    <span className={`rounded-pill px-2.5 py-0.5 text-xs font-medium ${tone}`}>{state}</span>
                  </div>
                  <p className="text-xs text-text-secondary">{c.question}</p>
                  {inconclusive && (
                    <p className="text-xs text-text-secondary">
                      {REASONS[String(m.reason)] ?? 'This check could not be run.'}
                      {num(m.historyCount) != null && num(m.minimumHistory) != null ? ` (${m.historyCount} available, ${m.minimumHistory} needed)` : ''} This says nothing either way.
                    </p>
                  )}
                  {ctx.map((l, i) => (
                    <p key={i} className="text-xs text-text-secondary">{l}</p>
                  ))}
                  {indicator && typeof indicator.detail.comparedWith === 'string' && <p className="text-xs text-text-secondary">Compared with: {indicator.detail.comparedWith}</p>}
                  {indicator && <p className="text-xs text-text-secondary">Evidence level: suspicious indicator. Strength is ordinal and uncalibrated; it is not proof and not a decision.</p>}
                  {refs.length > 0 && <p className="text-xs text-text-secondary">Earlier records compared: {refs.length} (listed under the indicator below).</p>}
                </li>
              )
            })}
          </ul>
        </>
      )}
    </section>
  )
}
