import { useCallback, useEffect, useRef, useState } from 'react'
import { AlertCircle, CheckCircle2, ThumbsDown, ThumbsUp } from 'lucide-react'
import { Button } from './ui/Button'
import { decideCheque, getChequeReviewState, type ChequeReviewState, type ReviewDecision } from '../lib/api'

export const STATUS_LABEL = { NONE: 'Awaiting review decision', OPEN: 'In manual review', APPROVED: 'Approved', REJECTED: 'Rejected', OTHER: 'Review recorded' } as const

export function statusOf(s: ChequeReviewState | null): keyof typeof STATUS_LABEL | null {
  if (!s) return null
  if (s.kind === 'NONE') return 'NONE'
  if (s.kind === 'OPEN') return 'OPEN'
  return s.caseSummary.outcome === 'APPROVED' ? 'APPROVED' : s.caseSummary.outcome === 'REJECTED' ? 'REJECTED' : 'OTHER'
}

interface DialogProps { chequeId: string; token: string; me: string; decision: ReviewDecision; onClose: () => void; onDone: (d: ReviewDecision) => void }

/** Confirmation for ONE cheque. Approve: optional note. Reject: a reason is required. One submission at a time. */
export function DecisionDialog({ chequeId, token, me, decision, onClose, onDone }: DialogProps) {
  const [note, setNote] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const lock = useRef(false)
  const reject = decision === 'REJECTED'

  async function submit() {
    if (lock.current) return
    if (reject && note.trim() === '') { setError('A reason is required to reject a cheque.'); return }
    lock.current = true
    setBusy(true)
    setError(null)
    try {
      await decideCheque(token, chequeId, decision, note.trim(), me)
      onDone(decision)
    } catch (e) {
      setError(e instanceof Error ? e.message : 'The decision could not be recorded.')
    } finally {
      lock.current = false
      setBusy(false)
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4">
      <div role="dialog" aria-modal="true" aria-label={reject ? 'Confirm rejection' : 'Confirm approval'} className="cd-card w-full max-w-md space-y-3 p-5">
        <h3 className="text-base font-semibold text-text-primary">{reject ? 'Reject this cheque?' : 'Approve this cheque?'}</h3>
        <p className="text-sm text-text-secondary">This records your decision on this one cheque. It is saved with your name and the time, and it cannot be changed afterwards. It triggers no payment.</p>
        <label className="block text-sm font-medium" htmlFor={`note-${chequeId}`}>{reject ? 'Reason for rejection (required)' : 'Review note (optional)'}</label>
        <textarea id={`note-${chequeId}`} value={note} onChange={(e) => setNote(e.target.value)} maxLength={1000} rows={3} className="w-full rounded-sm border border-border px-3 py-2 text-sm" />
        {error && (
          <div role="alert" className="flex items-start gap-2 rounded-md bg-danger-bg px-3 py-2 text-sm text-danger">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" /><span>{error}</span>
          </div>
        )}
        <div className="flex justify-end gap-2">
          <Button type="button" variant="secondary" onClick={onClose} disabled={busy}>Cancel</Button>
          <Button type="button" loading={busy} onClick={() => void submit()}>{reject ? 'Confirm rejection' : 'Confirm approval'}</Button>
        </div>
      </div>
    </div>
  )
}

/** Status plus Approve / Reject for the cheque details page. Buttons exist only while no final decision exists. */
export function ReviewerDecision({ chequeId, token, me, onDecided }: { chequeId: string; token: string; me: string; onDecided?: () => void }) {
  const [state, setState] = useState<ChequeReviewState | null>(null)
  const [dialog, setDialog] = useState<ReviewDecision | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)

  const load = useCallback(async () => {
    try { setState(await getChequeReviewState(token, chequeId)) } catch (e) { setError(e instanceof Error ? e.message : 'Could not load the review status.') }
  }, [token, chequeId])
  useEffect(() => { void load() }, [load])

  const st = statusOf(state)
  return (
    <section aria-label="Reviewer decision" className="cd-panel">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-base font-semibold text-text-primary">Reviewer decision</h3>
        {st && <span data-review-status={st} className="rounded-pill bg-accent-light px-2.5 py-0.5 text-xs font-medium text-secondary">{STATUS_LABEL[st]}</span>}
      </div>
      {state?.kind === 'FINAL' && state.caseSummary.completedAt && <p className="text-xs text-text-secondary">Decided by {state.caseSummary.assignedTo ?? 'a reviewer'}. This decision is final.</p>}
      {error && <div role="alert" className="rounded-md bg-danger-bg px-3 py-2 text-sm text-danger">{error}</div>}
      {notice && <div role="status" className="flex items-center gap-2 rounded-md bg-success-bg px-3 py-2 text-sm text-success"><CheckCircle2 className="h-4 w-4" aria-hidden="true" />{notice}</div>}
      {state && state.kind !== 'FINAL' && (
        <div className="flex flex-wrap gap-2">
          <Button type="button" onClick={() => setDialog('APPROVED')}><ThumbsUp className="mr-1.5 h-4 w-4" aria-hidden="true" />Approve</Button>
          <Button type="button" variant="secondary" onClick={() => setDialog('REJECTED')}><ThumbsDown className="mr-1.5 h-4 w-4" aria-hidden="true" />Reject</Button>
        </div>
      )}
      {dialog && (
        <DecisionDialog chequeId={chequeId} token={token} me={me} decision={dialog} onClose={() => setDialog(null)}
          onDone={(d) => { setDialog(null); setNotice(d === 'APPROVED' ? 'Cheque approved.' : 'Cheque rejected.'); void load(); onDecided?.() }} />
      )}
    </section>
  )
}
