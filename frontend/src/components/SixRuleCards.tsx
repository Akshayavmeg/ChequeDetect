import { useEffect, useState } from 'react'
import { getFieldValidation, type FieldComparisonRow, type FieldValidation, type ValidationRun } from '../lib/api'

type Tone = 'PASS' | 'FAIL' | 'DANGER' | 'INCONCLUSIVE' | 'NEUTRAL'
interface Badge { text: string; tone: Tone }

const TONE_CLASS: Record<Tone, string> = {
  PASS: 'bg-success-bg text-success',
  FAIL: 'bg-warning-bg text-warning',
  DANGER: 'bg-danger-bg text-danger',
  INCONCLUSIVE: 'bg-accent-light text-secondary',
  NEUTRAL: 'bg-surface-subtle text-text-secondary',
}
const NOT_RUN: Badge = { text: 'Not run', tone: 'NEUTRAL' }
const NOT_AVAILABLE: Badge = { text: 'Not available', tone: 'NEUTRAL' }



interface Card { id: string; title: string; badge: Badge; extracted: string | null; extractedNote?: string; reference: string | null; referenceNote?: string; explanation: string; extra?: string }

function build(run: ValidationRun | null, fv: FieldValidation | null): Card[] {
  const ran = run != null && run.status === 'COMPLETED'
  const row = (c: string): FieldComparisonRow | undefined => fv?.rows.find((r) => r.code === c)
  const notRunText = 'Run the validation to check this rule.'

  // 1. cheque series: presence of the OCR cheque number in the supplied historical dataset (not a bank-issued series check)
  const sRow = row('CHEQUE_SERIES_DATASET'), nRow = row('CHEQUE_NUMBER')
  const sb: Badge = !sRow ? (ran ? NOT_AVAILABLE : NOT_RUN) : sRow.result === 'MATCH' ? { text: 'Match', tone: 'PASS' } : sRow.result === 'MISMATCH' ? { text: 'Mismatch', tone: 'FAIL' } : NOT_AVAILABLE
  const series: Card = {
    id: 'series', title: 'Cheque Series Validation', badge: sb, extracted: sRow?.extracted ?? nRow?.extracted ?? null, extractedNote: nRow?.extractedBasis,
    reference: sRow?.reference ?? null, referenceNote: sRow?.reference ? 'Found in the supplied historical dataset' : undefined,
    explanation: sRow ? sRow.explanation : notRunText,
  }

  // 2. account status: the "Account Status" column of the supplied dataset, by exact account number (never inferred from cheque frequency)
  const aRow = row('ACCOUNT_STATUS_DATASET'), acc = row('ACCOUNT_NUMBER')
  const st = aRow?.reference ?? null
  const ab: Badge = !aRow ? (ran ? NOT_AVAILABLE : NOT_RUN) : st === 'ACTIVE' ? { text: 'ACTIVE', tone: 'PASS' } : st === 'INACTIVE' ? { text: st, tone: 'FAIL' } : st === 'CLOSED' || st === 'BLOCKED' ? { text: st, tone: 'DANGER' } : NOT_AVAILABLE
  const account: Card = {
    id: 'account', title: 'Account Status Validation', badge: ab, extracted: aRow?.extracted ?? acc?.extracted ?? null, extractedNote: acc?.extractedBasis,
    reference: st === 'ACTIVE' || st === 'INACTIVE' || st === 'CLOSED' || st === 'BLOCKED' ? st : null, referenceNote: st ? 'Account status in the supplied dataset' : undefined,
    explanation: aRow ? aRow.explanation : notRunText,
  }

  // 3. date window: VALID when the OCR account number exists in the supplied dataset, otherwise NOT_VALID (no date threshold)
  const dRow = row('DATE_WINDOW_DATASET'), dOcr = row('CHEQUE_DATE')
  const db: Badge = !dRow ? (ran ? NOT_AVAILABLE : NOT_RUN) : dRow.result === 'MATCH' ? { text: 'VALID', tone: 'PASS' } : { text: 'NOT_VALID', tone: 'DANGER' }
  const date: Card = {
    id: 'date', title: 'Cheque Date Window Validation', badge: db, extracted: dOcr?.extracted ?? null, extractedNote: dOcr?.extractedBasis,
    reference: dRow?.reference ?? null, explanation: dRow ? dRow.explanation : notRunText,
  }

  // 4. payee: against the reference payee of the same account number in the supplied dataset
  const pRow = row('PAYEE_DATASET'), pOcr = row('PAYEE_NAME')
  const pb: Badge = !pRow ? (ran ? NOT_AVAILABLE : NOT_RUN) : pRow.result === 'MATCH' ? { text: 'VALID', tone: 'PASS' } : pRow.result === 'MISMATCH' ? { text: 'INVALID', tone: 'DANGER' } : NOT_AVAILABLE
  const payee: Card = {
    id: 'payee', title: 'Payee Match Validation', badge: pb, extracted: pRow?.extracted ?? pOcr?.extracted ?? null, extractedNote: pOcr?.extractedBasis,
    reference: pRow?.reference ?? null, referenceNote: pRow?.reference ? 'Reference payee in the supplied dataset' : undefined, explanation: pRow ? pRow.explanation : notRunText,
  }

  // 5. duplicate: the account number already exists among previously uploaded cheques of this application (never the historical dataset; never a decision)
  const uRow = row('DUPLICATE_ACCOUNT')
  const ub: Badge = !uRow ? (ran ? NOT_AVAILABLE : NOT_RUN) : uRow.result === 'MATCH' ? { text: 'VALID', tone: 'PASS' } : uRow.result === 'MISMATCH' ? { text: 'DUPLICATE', tone: 'FAIL' } : NOT_AVAILABLE
  const dup: Card = {
    id: 'duplicate', title: 'Duplicate Cheque Validation', badge: ub, extracted: uRow?.extracted ?? null, extractedNote: uRow?.extractedBasis,
    reference: uRow?.reference ?? null, referenceNote: uRow ? 'Previously uploaded cheques in this application' : undefined, explanation: uRow ? uRow.explanation : notRunText,
  }

  return [series, account, date, payee, dup]
}

/**
 * The five rule-based validation cards of THIS cheque, in a fixed order. Each badge is the existing M5 rule outcome (or, for the amount check, the stored comparison); the values come
 * from the stored eight-field result of the same cheque, which stays intact internally. Missing reference data is "Not available", never a guess. Descriptive only: no decision.
 */
export function SixRuleCards({ chequeId, token, run, refreshKey }: { chequeId: string; token: string; run: ValidationRun | null; refreshKey: number }) {
  const [fv, setFv] = useState<FieldValidation | null | undefined>(undefined)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let alive = true
    getFieldValidation(token, chequeId)
      .then((d) => { if (alive) { setFv(d); setError(null) } })
      .catch((e) => { if (alive) setError(e instanceof Error ? e.message : 'Could not load the validation values.') })
    return () => { alive = false }
  }, [chequeId, token, refreshKey])

  if (fv === undefined && !error) return <p className="text-sm text-text-secondary">Loading validation…</p>
  const cards = build(run, fv ?? null)
  return (
    <div className="space-y-3">
      {error && <p role="alert" className="text-sm text-danger">{error}</p>}
      <ul className="grid grid-cols-1 items-stretch gap-4 lg:grid-cols-2 [&>*]:min-w-0" aria-label="Validation checks">
        {cards.map((c) => (
          <li key={c.id} className="h-full">
            <article aria-label={c.title} className="cd-card flex h-full flex-col gap-3 p-4">
              <div className="flex items-start justify-between gap-2">
                <h4 className="text-sm font-semibold text-text-primary">{c.title}</h4>
                <span className={`inline-block shrink-0 whitespace-nowrap rounded-pill px-2.5 py-0.5 text-xs font-medium ${TONE_CLASS[c.badge.tone]}`}>{c.badge.text}</span>
              </div>
              <dl className="grid grid-cols-1 gap-x-3 gap-y-1 text-sm sm:grid-cols-[8rem_minmax(0,1fr)]">
                <dt className="text-xs uppercase tracking-wide text-text-secondary">Extracted value</dt>
                <dd className="break-words">
                  {c.extracted ?? <span className="italic text-text-secondary">not read</span>}
                  {c.extracted && c.extractedNote && <span className="block text-xs text-text-secondary">{c.extractedNote}</span>}
                </dd>
                <dt className="text-xs uppercase tracking-wide text-text-secondary">Reference value</dt>
                <dd className="break-words">
                  {c.reference ?? <span className="italic text-text-secondary">none</span>}
                  {c.reference && c.referenceNote && <span className="block text-xs text-text-secondary">{c.referenceNote}</span>}
                </dd>
              </dl>
              <p className="break-words text-sm text-text-secondary">{c.explanation}</p>
              {c.extra && <p className="mt-auto break-words border-t border-border pt-2 text-xs text-text-secondary">{c.extra}</p>}
            </article>
          </li>
        ))}
      </ul>
      <p className="text-xs text-text-secondary">A failed or inconclusive check is not proof of fraud, and &quot;Not available&quot; means no valid reference exists. Nothing here is a decision.</p>
    </div>
  )
}

