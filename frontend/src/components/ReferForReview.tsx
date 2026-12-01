import { useState } from 'react'
import { Button } from './ui/Button'
import { ApiError, openReviewCase } from '../lib/api'

/** Lets an operator refer a cheque to manual review. It only opens a case: nothing is decided, approved, rejected or paid. */
export function ReferForReview({ chequeId, token }: { chequeId: string; token: string }) {
  const [state, setState] = useState<'idle' | 'busy' | 'done' | 'exists' | 'error'>('idle')
  const [message, setMessage] = useState<string | null>(null)
  async function refer() {
    setState('busy'); setMessage(null)
    try {
      await openReviewCase(token, chequeId)
      setState('done')
    } catch (e) {
      if (e instanceof ApiError && e.status === 409 && /already/i.test(e.message)) setState('exists')
      else { setState('error'); setMessage(e instanceof Error ? e.message : 'Could not refer this cheque.') }
    }
  }
  return (
    <section aria-label="Refer for manual review" className="cd-panel flex flex-wrap items-center gap-3 text-sm">
      <span className="text-text-secondary">If something looks wrong or unreadable, you can send this cheque to a reviewer. This does not approve, reject or pay anything.</span>
      {state === 'done' && <span role="status" className="font-medium text-text-primary">Referred: a reviewer will see it in the queue.</span>}
      {state === 'exists' && <span role="status" className="font-medium text-text-primary">Already in the review queue.</span>}
      {state === 'error' && <span role="alert" className="text-danger">{message}</span>}
      {state !== 'done' && state !== 'exists' && <Button variant="secondary" className="!px-3 !py-1.5" loading={state === 'busy'} onClick={() => void refer()}>Refer for manual review</Button>}
    </section>
  )
}
