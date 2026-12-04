import { useEffect, useState } from 'react'
import { getFieldValidation, type ComparisonResult, type FieldComparisonRow, type FieldValidation } from '../lib/api'

const TONE: Record<ComparisonResult | 'NOT_RUN', string> = {
  MATCH: 'bg-success-bg text-success',
  MISMATCH: 'bg-danger-bg text-danger',
  PARTIAL_MATCH: 'bg-warning-bg text-warning',
  INCONCLUSIVE: 'bg-accent-light text-secondary',
  NOT_AVAILABLE: 'bg-surface-subtle text-text-secondary',
  NOT_APPLICABLE: 'bg-surface-subtle text-text-secondary',
  NOT_ASSESSED: 'bg-surface-subtle text-text-secondary',
  NOT_RUN: 'bg-surface-subtle text-text-secondary',
}
const TEXT: Record<ComparisonResult | 'NOT_RUN', string> = {
  MATCH: 'Match',
  MISMATCH: 'Mismatch',
  PARTIAL_MATCH: 'Partial match',
  INCONCLUSIVE: 'Inconclusive',
  NOT_AVAILABLE: 'Not available',
  NOT_APPLICABLE: 'Not applicable',
  NOT_ASSESSED: 'Not assessed',
  NOT_RUN: 'Not run',
}

/**
 * The eight agreed validation groups, in cheque order. Each card shows its main check (banking records, policy or format rules) and, below it, ONE compact line
 * for the historical-dataset comparison of the same field. The Account Number card is bare on purpose: its status is the historical comparison, with only the two values.
 * Bank name and IFSC are one group. Every row comes from this cheque's stored eight-field result.
 */
interface CardDef { id: string; title: string; main: string[]; labels?: string[]; hist?: string; extra?: string }
const CARDS: CardDef[] = [
  { id: 'holder', title: 'Account Holder Name', main: ['ACCOUNT_HOLDER_NAME'], hist: 'ACCOUNT_HOLDER_HISTORICAL' },
  { id: 'account', title: 'Account Number', main: ['ACCOUNT_NUMBER_HISTORICAL'] },
  { id: 'payee', title: 'Payee Name', main: ['PAYEE_NAME'], hist: 'PAYEE_HISTORICAL' },
  { id: 'figures', title: 'Amount in Figures', main: ['AMOUNT_FIGURES'], hist: 'AMOUNT_FIGURES_HISTORICAL' },
  { id: 'words', title: 'Amount in Words', main: ['AMOUNT_WORDS'], hist: 'AMOUNT_WORDS_HISTORICAL', extra: 'FIGURES_VS_WORDS' },
  { id: 'date', title: 'Cheque Date', main: ['CHEQUE_DATE'], hist: 'CHEQUE_DATE_HISTORICAL' },
  { id: 'number', title: 'Cheque Number', main: ['CHEQUE_NUMBER'], hist: 'CHEQUE_NUMBER_HISTORICAL' },
  { id: 'bank', title: 'Bank Name & IFSC', main: ['BANK_NAME', 'IFSC'], labels: ['Bank name', 'IFSC code'], hist: 'BANK_IFSC_HISTORICAL' },
]

/** What the reference is, in plain words. Only a bank-verified source is ever called verified; everything else says what it is. */
const PROVENANCE: Record<string, string> = {
  MOCK: 'Mock banking data (fictional, development only)',
  NONE: 'No reference available',
  OPERATOR_CONFIRMED: 'Entered by the operator',
  VISUAL_TRANSCRIPTION: 'Visual transcription (not bank-verified)',
  CONFIGURED_POLICY: 'Configured policy (not a verified bank policy)',
  FORMAT_RULES: 'Format rules',
  INTERNAL_RECORD: 'This system’s records',
  THIS_CHEQUE: 'This cheque (internal consistency)',
  BANK_VERIFIED: 'Bank-verified record',
  OCR_UNVERIFIED: 'Unverified OCR',
}

const NONE = <span className="italic text-text-secondary">none</span>

/** The first sentence only: the full explanation stays in the stored result. */
const brief = (text: string) => text.split(/(?<=[.!?])\s+/)[0] ?? text

function Badge({ result }: { result: ComparisonResult | 'NOT_RUN' }) {
  return <span className={`inline-block shrink-0 whitespace-nowrap rounded-pill px-2.5 py-0.5 text-xs font-medium ${TONE[result]}`}>{TEXT[result]}</span>
}

const DT = 'text-xs uppercase tracking-wide text-text-secondary'
const DL = 'grid grid-cols-1 gap-x-3 gap-y-1 text-sm sm:grid-cols-[8rem_minmax(0,1fr)]'

function Extracted({ row }: { row: FieldComparisonRow }) {
  return (
    <>
      <dt className={DT}>Extracted value</dt>
      <dd className="break-words">
        {row.extracted ?? <span className="italic text-text-secondary">not read</span>}
        <span className="block text-xs text-text-secondary">{row.extractedBasis}</span>
      </dd>
      <dt className={DT}>Reference value</dt>
      <dd className="break-words">{row.reference ?? NONE}</dd>
    </>
  )
}

/** The Account Number card: the status is in the header; only the two values are shown. */
function AccountEntry({ row }: { row: FieldComparisonRow }) {
  return (
    <div data-result={row.result}>
      <dl className={DL}><Extracted row={row} /></dl>
    </div>
  )
}

function Entry({ row, label }: { row: FieldComparisonRow | undefined; label?: string }) {
  if (!row) {
    return (
      <div className="space-y-1">
        {label && (
          <div className="flex items-center justify-between gap-2">
            <h5 className="text-sm font-medium text-text-primary">{label}</h5>
            <Badge result="NOT_RUN" />
          </div>
        )}
        <p className="text-sm text-text-secondary">Not run yet. Run the validation to compare this field.</p>
      </div>
    )
  }
  return (
    <div className="space-y-2" data-result={row.result}>
      {label && (
        <div className="flex items-center justify-between gap-2">
          <h5 className="text-sm font-medium text-text-primary">{label}</h5>
          <Badge result={row.result} />
        </div>
      )}
      <dl className={DL}>
        <Extracted row={row} />
        <dt className={DT}>Evidence source</dt>
        <dd className="break-words">
          {row.referenceSource}
          <span className="block text-xs text-text-secondary">{PROVENANCE[row.referenceProvenance] ?? row.referenceProvenance}</span>
        </dd>
      </dl>
      <p className="break-words text-sm text-text-secondary">{brief(row.explanation)}</p>
    </div>
  )
}

/** One compact line per card for the historical-dataset comparison of the same field (a research reference, never banking verification). */
function HistoricalLine({ row }: { row: FieldComparisonRow }) {
  const sealed = row.referenceSource.includes('Sealed Test')
  return (
    <div className="space-y-1 border-t border-border pt-3 text-sm" data-result={row.result} data-historical={row.code}>
      <div className="flex items-center justify-between gap-2">
        <span className="font-medium text-text-primary">Historical dataset</span>
        <Badge result={row.result} />
      </div>
      <p className="break-words text-text-secondary">
        {brief(row.explanation)}
        {sealed && <span className="block text-xs">Includes sealed-test records (disclosed).</span>}
      </p>
    </div>
  )
}

/**
 * The Validation section's content: exactly eight cards for the eight agreed field groups of THIS cheque, from the stored eight-field validation. "Not available /
 * not applicable / not assessed" mean the field could not be evaluated, not that it passed. Descriptive only: no score and no decision. The parent keys this
 * component by cheque so another cheque's data can never show.
 */
export function FieldValidationDashboard({ chequeId, token, refreshKey }: { chequeId: string; token: string; refreshKey: number }) {
  const [data, setData] = useState<FieldValidation | null | undefined>(undefined)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let alive = true
    getFieldValidation(token, chequeId)
      .then((d) => { if (alive) { setData(d); setError(null) } })
      .catch((e) => { if (alive) setError(e instanceof Error ? e.message : 'Could not load the field validation.') })
    return () => { alive = false }
  }, [chequeId, token, refreshKey])

  if (error) return <p role="alert" className="text-sm text-danger">{error}</p>
  if (data === undefined) return <p className="text-sm text-text-secondary">Loading validation…</p>

  const byCode = new Map((data?.rows ?? []).map((r) => [r.code, r]))
  return (
    <div className="space-y-3">
      {data === null && (
        <p className="rounded-md bg-surface-subtle px-4 py-3 text-sm text-text-secondary">The validation has not been run for this cheque yet.</p>
      )}
      <ul className="grid grid-cols-1 items-stretch gap-4 lg:grid-cols-2 [&>*]:min-w-0" aria-label="Validation fields">
        {CARDS.map((c) => {
          const rows = c.main.map((code) => byCode.get(code))
          const combined = c.main.length > 1
          const hist = c.hist ? byCode.get(c.hist) : undefined
          const extra = c.extra ? byCode.get(c.extra) : undefined
          return (
            <li key={c.id} className="h-full">
              <article aria-label={c.title} className="cd-card flex h-full flex-col gap-3 p-4">
                <div className="flex items-start justify-between gap-2">
                  <h4 className="text-sm font-semibold text-text-primary">{c.title}</h4>
                  {!combined && <Badge result={rows[0]?.result ?? 'NOT_RUN'} />}
                </div>
                {c.id === 'account' ? (
                  rows[0] ? <AccountEntry row={rows[0]} /> : <Entry row={undefined} />
                ) : combined ? (
                  <div className="space-y-4 divide-y divide-border [&>*:not(:first-child)]:pt-3">
                    {rows.map((r, i) => <Entry key={c.main[i]} row={r} label={c.labels?.[i]} />)}
                  </div>
                ) : (
                  <Entry row={rows[0]} />
                )}
                {extra && (
                  <div className="mt-auto space-y-1 border-t border-border pt-3 text-sm" data-result={extra.result}>
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-medium text-text-primary">Compared with the amount in figures</span>
                      <Badge result={extra.result} />
                    </div>
                    <p className="break-words text-text-secondary">{brief(extra.explanation)}</p>
                  </div>
                )}
                {hist && <div className={extra ? '' : 'mt-auto'}><HistoricalLine row={hist} /></div>}
              </article>
            </li>
          )
        })}
      </ul>
      {data && (
        <p className="text-xs text-text-secondary">
          A mismatch is not proof of fraud, and &quot;Not available&quot; means no valid reference exists. The historical dataset is a visual transcription, not bank-verified data.
          Nothing here is a decision.
        </p>
      )}
    </div>
  )
}
