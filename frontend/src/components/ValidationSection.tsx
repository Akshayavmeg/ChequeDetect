import { useCallback, useEffect, useState } from 'react'
import { FieldComparisonTable } from './FieldComparisonTable'
import { AlertCircle, AlertTriangle } from 'lucide-react'
import { Button } from './ui/Button'
import { getValidation, runValidation, type Outcome, type RuleName, type RuleResultView, type ValidationRun } from '../lib/api'

const RULE_LABELS: Record<RuleName, string> = {
  CHEQUE_SERIES: 'Cheque number & series',
  ACCOUNT_STATUS: 'Account status',
  CHEQUE_DATE: 'Cheque date',
  PAYEE_MATCH: 'Payee match',
  DUPLICATE: 'Duplicate check',
  IFSC_BANK: 'IFSC & bank',
}

const OUTCOME_LABELS: Record<Outcome, string> = {
  PASS: 'Passed',
  FAIL: 'Failed',
  INCONCLUSIVE: 'Inconclusive',
  NOT_APPLICABLE: 'Not applicable',
  ERROR: 'Could not be evaluated',
}

const OUTCOME_CLASS: Record<Outcome, string> = {
  PASS: 'bg-success-bg text-success',
  FAIL: 'bg-warning-bg text-warning',
  INCONCLUSIVE: 'bg-accent-light text-secondary',
  NOT_APPLICABLE: 'bg-surface-subtle text-text-secondary',
  ERROR: 'bg-danger-bg text-danger',
}

const SOURCE_LABELS: Record<string, string> = {
  OPERATOR_CONFIRMED: 'operator confirmed',
  OPERATOR_PROVIDED: 'operator provided',
  AUTHORITATIVE_DATA: 'banking data',
  INTERNAL_RECORD: 'system records',
  SYSTEM_CLOCK_CONFIG: 'date and policy settings',
  OCR_EVALUATED_RULE: 'OCR (tested rule)',
  OCR_PROXY: 'OCR (indicative)',
  OCR_UNVERIFIED: 'OCR (unverified)',
  NOT_AVAILABLE: 'not available',
}

const CODES: Record<string, string> = {
  ACCOUNT_NOT_CONFIRMED: 'The account number has not been confirmed.',
  ACCOUNT_MARKED_UNREADABLE: 'The account number was marked as unreadable.',
  ACCOUNT_NOT_FOUND: 'The confirmed account number was not found in the banking records.',
  ACCOUNT_AMBIGUOUS: 'More than one account matches the confirmed number.',
  ACCOUNT_CLOSED: 'The account is closed.',
  ACCOUNT_FROZEN: 'The account is frozen.',
  BANKING_DATA_UNAVAILABLE: 'Banking data is not available.',
  CHEQUE_NUMBER_MISSING: 'No cheque number was read.',
  CHEQUE_NUMBER_LOW_RELIABILITY: 'The cheque number was read with low reliability, so it is shown for information only.',
  CHEQUE_NUMBER_OUT_OF_SERIES: 'The cheque number is outside the series issued to this account.',
  CHEQUE_SERIES_CANCELLED: 'The cheque number is in a cancelled series.',
  CHEQUE_DATE_NOT_CONFIRMED: 'The cheque date has not been confirmed.',
  CHEQUE_DATE_MARKED_UNREADABLE: 'The cheque date was marked as unreadable.',
  CHEQUE_FUTURE_DATED: 'The cheque is dated in the future.',
  CHEQUE_EXPIRED: 'The cheque is older than the validity period.',
  DATE_POLICY_UNCONFIRMED: 'The date policy is a development assumption, not confirmed by the bank.',
  PAYEE_NO_EXPECTED_VALUE: 'No expected payee was provided, so nothing was checked.',
  PAYEE_NOT_CONFIRMED: 'The payee has not been confirmed.',
  PAYEE_MARKED_UNREADABLE: 'The payee was marked as unreadable.',
  PAYEE_POSSIBLE_MISMATCH_UNCONFIRMED: 'The unconfirmed reading looks different from the expected payee. Check the image.',
  PAYEE_PARTIAL_MATCH: 'The payee only partly matches the expected name.',
  PAYEE_MISMATCH: 'The payee does not match the expected name.',
  DUPLICATE_FILE_SHA256: 'The same file was uploaded for another cheque.',
  DUPLICATE_CHEQUE_REFERENCE: 'Another cheque in this system has the same bank, account and cheque number.',
  PRIOR_CHEQUE_NUMBER_UNRELIABLE: 'An earlier cheque may match, but its number was read unreliably.',
  IFSC_MISSING: 'No IFSC was read.',
  IFSC_LOW_RELIABILITY: 'The IFSC was read with low reliability.',
  IFSC_NOT_IN_REFERENCE: 'The bank of this IFSC is not in the reference list.',
  IFSC_ACCOUNT_MISMATCH: 'The IFSC differs from the account’s registered IFSC.',
  IFSC_BANK_CODE_MISMATCH: 'The IFSC belongs to a different bank than the account.',
  BANK_NAME_NOT_CORROBORATED: 'The bank name read from the image does not agree with the IFSC.',
  RULE_ERROR: 'This check could not be evaluated.',
  GUARD_DOWNGRADED: 'This result was adjusted by the evidence checks.',
}

interface Props {
  chequeId: string
  token: string
  canRun: boolean
  /** Changes whenever a confirmation changed, so the stale marker is re-read. */
  refreshKey: number
}

function Row({ r, mock }: { r: RuleResultView; mock: boolean }) {
  const sources = Array.from(
    new Set(
      r.evidence
        .filter((e) => e.role !== 'INFORMATIONAL')
        .map((e) => (e.source === 'AUTHORITATIVE_DATA' && mock ? 'mock banking data' : SOURCE_LABELS[e.source] ?? e.source)),
    ),
  )
  return (
    <li className="space-y-1 px-4 py-3 text-sm">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="font-medium">{RULE_LABELS[r.rule]}</span>
        <span className={`rounded-pill px-2.5 py-0.5 text-xs font-medium ${OUTCOME_CLASS[r.outcome]}`}>{OUTCOME_LABELS[r.outcome]}</span>
      </div>
      {r.codes.length > 0 && (
        <ul className="list-disc space-y-0.5 pl-5 text-text-secondary">
          {r.codes.map((c) => (
            <li key={c}>{CODES[c] ?? c}</li>
          ))}
        </ul>
      )}
      {r.references.map((ref) => (
        <p key={ref.id + ref.matchedOn} className="text-xs text-text-secondary">
          Matching cheque record: <span className="font-mono">{ref.id}</span>
        </p>
      ))}
      {r.policy?.status === 'DEVELOPMENT_ASSUMPTION' && (
        <p className="text-xs text-warning">Date policy is a development assumption, not confirmed by the bank.</p>
      )}
      <p className="text-xs text-text-secondary">Based on: {sources.length ? sources.join(', ') : 'no inputs'}</p>
      {r.manualReview && <p className="text-xs font-medium text-warning">A person should check this result.</p>}
    </li>
  )
}

export function ValidationSection({ chequeId, token, canRun, refreshKey }: Props) {
  const [run, setRun] = useState<ValidationRun | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [running, setRunning] = useState(false)

  const load = useCallback(async () => {
    try {
      setRun(await getValidation(token, chequeId))
      setError(null)
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not load the validation result.')
    }
  }, [token, chequeId])

  useEffect(() => {
    void load()
  }, [load, refreshKey])

  async function start() {
    setRunning(true)
    setError(null)
    try {
      setRun(await runValidation(token, chequeId))
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not run the validation.')
    } finally {
      setRunning(false)
    }
  }

  const ran = run != null && run.status === 'COMPLETED'
  const mock = run?.bankingSource === 'MOCK'

  return (
    <section aria-label="Validation" className="cd-panel">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-base font-semibold text-text-primary">Validation</h3>
        <div className="flex items-center gap-2">
          {mock && <span className="rounded-pill bg-surface-subtle px-2.5 py-0.5 text-xs font-medium text-text-secondary">Mock banking data</span>}
          {canRun && (
            <Button onClick={start} loading={running}>
              {ran ? 'Re-run validation' : 'Run validation'}
            </Button>
          )}
        </div>
      </div>

      {error && (
        <div role="alert" className="flex items-start gap-2 rounded-md bg-danger-bg px-4 py-3 text-sm text-danger">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{error}</span>
        </div>
      )}

      {run && !ran && !error && <p className="text-sm text-text-secondary">Validation has not been run for this cheque.</p>}

      {ran && run.stale && (
        <p className="rounded-md bg-warning-bg px-4 py-3 text-sm text-warning">Inputs changed since this run. Run the validation again to update it.</p>
      )}
      {ran && run.manualReviewRequired && (
        <div className="flex items-start gap-2 rounded-md bg-warning-bg px-4 py-3 text-sm text-warning">
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>Review needed: at least one check is failed or inconclusive.</span>
        </div>
      )}

      {ran && (
        <ul className="divide-y divide-border rounded-md border border-border" aria-label="Validation results">
          {run.results.map((r) => (
            <Row key={r.rule} r={r} mock={mock} />
          ))}
        </ul>
      )}
      <FieldComparisonTable chequeId={chequeId} token={token} refreshKey={refreshKey * 1000 + (run?.runNumber ?? 0)} />
      {ran && (
        <p className="text-xs text-text-secondary">
          Run {run.runNumber}. Validation results are not a fraud assessment or an approval decision.
        </p>
      )}
    </section>
  )
}
