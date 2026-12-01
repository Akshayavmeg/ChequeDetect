import { useCallback, useEffect, useState } from 'react'
import { AlertCircle } from 'lucide-react'
import { Button } from './ui/Button'
import { computeDecision, getDecision, type DecisionReason, type DecisionRecommendation, type DecisionRiskCategory, type DecisionSourceState, type DecisionView } from '../lib/api'

/**
 * The M8 recommendation for ADMIN and REVIEWER (the page is route-guarded and the backend enforces the roles). It is a recommendation for a person, never a decision:
 * it shows what the evidence looked like (kept apart from the recommendation), the reasons with their codes, and what was not assessed. No score, probability or
 * confidence exists in the data, so none is shown. "Manual review" is a routing, distinct from approval and from rejection.
 */
const RECOMMENDATION: Record<DecisionRecommendation, string> = {
  MANUAL_REVIEW: 'Send to manual review',
  APPROVE: 'No concern identified under the configured checks',
  REJECT: 'Rejection recommendations are not enabled in this release',
}

const CATEGORY: Record<DecisionRiskCategory, string> = {
  BLOCKED: 'Blocked by a confirmed rule',
  HIGH_CONCERN: 'High concern: prompt review',
  ELEVATED_CONCERN: 'Elevated concern: review',
  NOT_ASSESSABLE: 'Not enough assessed evidence',
  NO_CONCERN_IDENTIFIED: 'No concern identified (this is not verification)',
}

const SOURCE: Record<DecisionSourceState, string> = {
  COMPLETE: 'Complete and current',
  MISSING: 'Not run',
  RUNNING: 'In progress',
  FAILED: 'Failed',
  STALE: 'Out of date',
  ERROR: 'Contains an error',
  UNRECOGNISED: 'Not understood',
}

const GROUPS: { category: DecisionReason['category'][]; title: string }[] = [
  { category: ['HARD_GATE'], title: 'Confirmed rule failures' },
  { category: ['VERIFIED_FACT'], title: 'Verified facts' },
  { category: ['INDICATOR'], title: 'Indicators (uncalibrated, never proof)' },
  { category: ['INPUT'], title: 'Missing, out-of-date or failed evidence' },
  { category: ['DATA_QUALITY', 'COVERAGE'], title: 'What has not been assessed' },
  { category: ['POLICY'], title: 'Policy' },
]

const REASONS: Record<string, string> = {
  M5_NOT_RUN: 'Validation has not been run for this cheque.',
  M5_RUN_FAILED: 'The last validation run failed.',
  M5_STALE_INPUT: 'The cheque text or confirmations changed after the last validation. Run validation again.',
  M5_INPUT_UNRECOGNISED: 'The validation result could not be understood.',
  M5_RULE_ERROR: 'A validation rule could not be evaluated.',
  M5_CRITICAL_FAILURE: 'A validation rule whose policy is confirmed failed.',
  M5_RULE_FAILED: 'A validation rule failed.',
  M5_MANUAL_REVIEW_FLAGGED: 'Validation flagged this cheque for a person to check.',
  FRAUD_NOT_RUN: 'Fraud analysis has not been run for this cheque.',
  FRAUD_RUN_IN_PROGRESS: 'Fraud analysis is still running.',
  FRAUD_RUN_FAILED: 'The last fraud analysis did not finish.',
  FRAUD_STALE_INPUT: 'The fraud analysis is out of date. Run it again.',
  FRAUD_INPUT_UNRECOGNISED: 'The fraud analysis result could not be understood.',
  FRAUD_MODULE_ERROR: 'A fraud analysis module failed.',
  M6_VERIFIED_FINDING: 'A verified fact was recorded. A fact is not a conclusion that fraud occurred.',
  M6_INDICATOR: 'An indicator of moderate or higher strength was raised. Indicators are not proof.',
  M6_INDICATOR_WEAK: 'A weak indicator was noted. It does not by itself change the recommendation.',
  M6_INCONCLUSIVE_FINDING: 'A check was inconclusive. This says nothing either way and prevents approval.',
  M6_PRIORITY_BAND_ELEVATED: 'The fraud analysis raised an elevated review priority.',
  M6_PRIORITY_BAND_HIGH: 'The fraud analysis raised a high review priority.',
  CONFIRMATION_INCOMPLETE: 'A required value has not been confirmed by an operator.',
  RULE_INCONCLUSIVE: 'A validation rule was inconclusive.',
  REQUIRED_MODULE_NOT_ASSESSED: 'A required fraud analysis module was not assessed.',
  MODULE_NOT_ASSESSED: 'This fraud analysis module was not assessed. It is not required for a recommendation under the current policy.',
  MODULE_INCONCLUSIVE: 'This fraud analysis module was inconclusive.',
  APPROVAL_POLICY_NOT_CONFIRMED: 'The approval policy is not switched on, so every cheque goes to a person.',
}

const word = (s: string) => s.replace(/_/g, ' ').toLowerCase()
const reasonText = (r: DecisionReason) => REASONS[r.code] ?? word(r.code)

interface Props {
  chequeId: string
  token: string
  canRun: boolean
}

export function DecisionPanel({ chequeId, token, canRun }: Props) {
  const [view, setView] = useState<DecisionView | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const load = useCallback(async () => {
    try {
      setView(await getDecision(token, chequeId))
      setError(null)
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not load the recommendation.')
    }
  }, [token, chequeId])

  useEffect(() => {
    void load()
  }, [load])

  async function compute() {
    setBusy(true)
    setError(null)
    try {
      setView(await computeDecision(token, chequeId))
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not compute the recommendation.')
    } finally {
      setBusy(false)
    }
  }

  const done = view && view.status !== 'NOT_RUN'
  const reasons = view?.reasons ?? []

  return (
    <section aria-label="Recommendation" className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="text-sm text-text-secondary">{view?.notice ?? 'A recommendation, not a decision. A person must review the evidence.'}</p>
        {canRun && (
          <Button onClick={compute} loading={busy}>
            {done ? 'Recompute recommendation' : 'Compute recommendation'}
          </Button>
        )}
      </div>

      {error && (
        <div role="alert" className="flex items-start gap-2 rounded-md bg-danger-bg px-4 py-3 text-sm text-danger">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{error}</span>
        </div>
      )}
      {view?.status === 'NOT_RUN' && <p className="text-sm text-text-secondary">No recommendation has been computed for this cheque.</p>}
      {view?.status === 'FAILED' && <p className="text-sm text-danger">The recommendation could not be computed ({view.errorCode}). The cheque goes to a person. You can try again.</p>}
      {view?.stale && <p className="rounded-md bg-surface-subtle px-4 py-3 text-sm text-text-secondary">Inputs changed since this recommendation. Recompute it to update it.</p>}

      {done && view.recommendation && view.riskCategory && (
        <>
          <div className="rounded-md border border-border bg-gradient-to-br from-[#E8F0FC] to-white px-5 py-4">
            <p className="text-xs uppercase tracking-wide text-text-secondary">Recommendation for a person</p>
            <p className="mt-1 text-lg font-semibold text-text-primary">{RECOMMENDATION[view.recommendation]}</p>
            <p className="mt-1 text-sm text-text-secondary">{CATEGORY[view.riskCategory]}</p>
          </div>

          {view.evidenceStatus && (
            <div>
              <h3 className="text-sm font-semibold text-text-primary">Evidence status (separate from the recommendation)</h3>
              <dl className="mt-1 grid gap-1 text-sm sm:grid-cols-2">
                <div className="flex justify-between gap-2"><dt className="text-text-secondary">Validation</dt><dd>{SOURCE[view.evidenceStatus.m5]}</dd></div>
                <div className="flex justify-between gap-2"><dt className="text-text-secondary">Fraud analysis</dt><dd>{SOURCE[view.evidenceStatus.fraud]}</dd></div>
                <div className="flex justify-between gap-2"><dt className="text-text-secondary">Required checks assessed</dt><dd>{view.evidenceStatus.coverageComplete ? 'Yes' : 'No'}</dd></div>
              </dl>
            </div>
          )}

          {GROUPS.map((g) => {
            const items = reasons.filter((r) => g.category.includes(r.category))
            if (items.length === 0) return null
            return (
              <div key={g.title}>
                <h3 className="text-sm font-semibold text-text-primary">{g.title}</h3>
                <ul className="mt-1 space-y-1 text-sm">
                  {items.map((r, i) => (
                    <li key={`${r.code}-${i}`} className="rounded-md bg-surface-subtle px-3 py-2">
                      <span>{reasonText(r)}</span>
                      {r.codes.length > 0 && <span className="ml-2 text-xs text-text-secondary">({r.codes.map(word).join(', ')})</span>}
                    </li>
                  ))}
                </ul>
              </div>
            )
          })}

          {view.limitations && view.limitations.length > 0 && (
            <p className="text-xs text-text-secondary">
              {view.limitations.includes('INDICATORS_ARE_NOT_PROOF_OF_FRAUD') && 'Indicators are not proof of fraud. '}
              {view.limitations.includes('DEVELOPMENT_DATA') && 'Development data was used. '}
              Policy {view.policyVersion}, engine {view.engineVersion}, recommendation only.
            </p>
          )}
        </>
      )}
    </section>
  )
}
