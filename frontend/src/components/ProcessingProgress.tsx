import { useCallback, useEffect, useState } from 'react'
import { Button } from './ui/Button'
import { getProgress, type ChequeProgress } from '../lib/api'

const MARK = { COMPLETED: '✔', RUNNING: '…', PENDING: '○', FAILED: '✖', SKIPPED: '–' } as const
const WORD = { COMPLETED: 'done', RUNNING: 'running', PENDING: 'waiting', FAILED: 'failed', SKIPPED: 'skipped (switched off)' } as const

/** Real processing progress for one cheque: stages completed over stages enabled, read from saved results only (never a timer). It reaches 100% only when every enabled stage has its result saved.
 *  Because it is read from the server it is the same after navigating away and back. `refreshKey` makes it re-read when something on the page changed. */
export function ProcessingProgress({ chequeId, token, refreshKey, onRetryOcr }: { chequeId: string; token: string; refreshKey?: string | number; onRetryOcr?: () => void }) {
  const [p, setP] = useState<ChequeProgress | null>(null)
  const [error, setError] = useState(false)
  const load = useCallback(async () => {
    try { setP(await getProgress(token, chequeId)); setError(false) } catch { setError(true) }
  }, [token, chequeId])
  useEffect(() => { void load() }, [load, refreshKey])
  const running = p?.stages.some((s) => s.status === 'RUNNING')
  useEffect(() => {
    if (!running) return // poll only while something is actually running
    const t = setTimeout(() => void load(), 2000)
    return () => clearTimeout(t)
  }, [running, p, load])

  if (error && !p) return <p role="alert" className="text-sm text-danger">The processing progress could not be loaded. <button className="underline" onClick={() => void load()}>Retry</button></p>
  if (!p) return null
  return (
    <section aria-label="Processing progress" className="rounded-md border border-border bg-surface-subtle px-4 py-3 text-sm">
      <div className="mb-2 flex items-center justify-between">
        <span className="font-semibold text-primary">Processing progress</span>
        <span aria-label="Percent complete" className="font-semibold text-secondary">{p.percent}%</span>
      </div>
      <div role="progressbar" aria-valuemin={0} aria-valuemax={100} aria-valuenow={p.percent} className="mb-3 h-2.5 w-full overflow-hidden rounded-pill bg-accent-light"><div className={`h-2.5 rounded-pill transition-all ${p.anyFailed ? 'bg-danger' : 'bg-secondary'}`} style={{ width: `${p.percent}%` }} /></div>
      <ul className="space-y-0.5">
        {p.stages.map((s) => (
          <li key={s.key} data-status={s.status} className={s.status === 'SKIPPED' || s.status === 'PENDING' ? 'text-text-secondary' : s.status === 'FAILED' ? 'text-danger' : s.status === 'RUNNING' ? 'font-medium text-secondary' : 'text-text-primary'}>
            <span aria-hidden="true" className={s.status === 'COMPLETED' ? 'text-success' : ''}>{MARK[s.status]}</span> {s.label}: {WORD[s.status]}{s.status === 'FAILED' && s.errorCode ? ` (${s.errorCode})` : ''}
            {s.key === 'OCR' && s.status === 'FAILED' && s.retryable && onRetryOcr && <Button variant="secondary" className="ml-2 !px-2 !py-0.5" onClick={onRetryOcr}>Retry</Button>}
          </li>
        ))}
      </ul>
      {p.allDone && <p className="mt-1 text-text-secondary">Every enabled step has its result saved.</p>}
    </section>
  )
}
