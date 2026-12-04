import { useCallback, useEffect, useState } from 'react'
import { SixRuleCards } from './SixRuleCards'
import { AlertCircle, ArrowRight } from 'lucide-react'
import { Link, useInRouterContext } from 'react-router-dom'
import { Button } from './ui/Button'
import { getValidation, runValidation, type ValidationRun } from '../lib/api'

interface Props {
  chequeId: string
  token: string
  canRun: boolean
  /** Changes whenever a confirmation changed, so the stale marker is re-read. */
  refreshKey: number
}

/** The button is a plain link (works with or without a router context) to the Fraud Detection workspace for this cheque. */
function ProceedToFraud({ chequeId }: { chequeId: string }) {
  const inRouter = useInRouterContext()
  const to = `/fraud-analysis?cheque=${encodeURIComponent(chequeId)}`
  const cls = 'inline-flex items-center gap-2 rounded-md bg-primary px-5 py-2.5 text-sm font-semibold text-white hover:opacity-90'
  return inRouter ? <Link to={to} className={cls}>Proceed to Fraud Detection <ArrowRight className="h-4 w-4" aria-hidden="true" /></Link> : <a href={to} className={cls}>Proceed to Fraud Detection</a>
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
    <section aria-label="Validation" className="cd-panel w-full min-w-0">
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
      <SixRuleCards key={chequeId} chequeId={chequeId} token={token} run={run} refreshKey={refreshKey * 1000 + (run?.runNumber ?? 0)} />
      <p className="text-xs text-text-secondary">Validation results are not a fraud assessment or an approval decision.</p>
      <div className="mt-3 flex justify-end"><ProceedToFraud chequeId={chequeId} /></div>
    </section>
  )
}
