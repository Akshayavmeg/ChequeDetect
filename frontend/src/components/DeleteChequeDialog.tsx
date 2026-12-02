import { useState } from 'react'
import { Button } from './ui/Button'
import { Modal } from './ui/Modal'
import { deleteCheque } from '../lib/api'

/** Confirmation for the global soft delete. The warning says it affects every user. */
export function DeleteChequeDialog({ chequeId, name, token, onClose, onDeleted }: { chequeId: string; name: string; token: string; onClose: () => void; onDeleted: () => void }) {
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  async function confirm() {
    setBusy(true); setError(null)
    try { await deleteCheque(token, chequeId, reason); onDeleted() } catch (e) { setError(e instanceof Error ? e.message : 'Could not delete the cheque.'); setBusy(false) }
  }
  return (
    <Modal open title="Delete cheque" onClose={onClose}>
      <p className="text-sm">Delete <span className="font-semibold">{name}</span>?</p>
      <p className="mt-2 rounded-md bg-warning-bg p-3 text-sm text-warning">This deletion affects all users: the cheque disappears from the Operator, Reviewer and Admin views, from Validation, Fraud Detection, Funds Availability, search and reports, and no further processing is possible. The audit record of the deletion is kept.</p>
      <label className="mt-3 block text-sm">Reason (optional)
        <input value={reason} onChange={(e) => setReason(e.target.value)} maxLength={500} className="mt-1 w-full rounded-sm border border-border p-2" />
      </label>
      {error && <p role="alert" className="mt-2 text-sm text-danger">{error}</p>}
      <div className="mt-4 flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose} disabled={busy}>Cancel</Button>
        <Button onClick={() => void confirm()} loading={busy}>Delete for everyone</Button>
      </div>
    </Modal>
  )
}
