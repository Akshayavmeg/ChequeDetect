import { useCallback, useEffect, useState } from 'react'
import { Button } from './ui/Button'
import { ApiError, confirmFieldAbsence, getFieldDetection, revokeFieldAbsence, runFieldDetection, type FieldDetectionRun } from '../lib/api'

const TEXT = { DETECTED: 'Found by the detector', NOT_DETECTED_NEEDS_REVIEW: 'Not detected: needs review (NOT proof the field is absent)', FIELD_ABSENT_CONFIRMED: 'Absence confirmed by an operator' } as const

/** EXPERIMENTAL field localisation. Locates fields only; reads no text. Only an operator or administrator can confirm that a field is absent, with a written reason. Hidden while the feature is off. */
export function FieldDetectionPanel({ chequeId, token, canWrite }: { chequeId: string; token: string; canWrite: boolean }) {
  const [run, setRun] = useState<FieldDetectionRun | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [noteFor, setNoteFor] = useState<string | null>(null)
  const [note, setNote] = useState('')

  const load = useCallback(async () => { try { setRun(await getFieldDetection(token, chequeId)) } catch { setRun(null) } }, [token, chequeId])
  useEffect(() => { void load() }, [load])

  async function act(fn: () => Promise<FieldDetectionRun>) {
    setBusy(true); setError(null)
    try { setRun(await fn()); setNoteFor(null); setNote('') } catch (e) { setError(e instanceof ApiError || e instanceof Error ? e.message : 'The request failed.') } finally { setBusy(false) }
  }

  if (!run || run.status === 'DISABLED') return null
  return (
    <section aria-label="Field localisation (experimental)" className="cd-panel text-sm">
      <h3 className="font-semibold">Field localisation (experimental)</h3>
      <p className="text-text-secondary">{run.notice}</p>
      {canWrite && <Button variant="secondary" className="!px-3 !py-1.5" loading={busy} onClick={() => void act(() => runFieldDetection(token, chequeId))}>Run field localisation</Button>}
      {run.status === 'FAILED' && <p role="alert" className="text-danger">The detector did not return a usable result ({run.errorCode}). Nothing was changed.</p>}
      {run.status === 'COMPLETED' && (
        <ul className="space-y-1">
          {run.states.map((s) => (
            <li key={s.fieldClass} data-state={s.state}>
              {s.fieldClass}: {TEXT[s.state]}{s.conflict ? ' (conflict: detected after absence was confirmed)' : ''}
              {canWrite && s.state === 'NOT_DETECTED_NEEDS_REVIEW' && <Button variant="secondary" className="ml-2 !px-2 !py-0.5" onClick={() => setNoteFor(s.fieldClass)}>Confirm absent</Button>}
              {canWrite && s.state === 'FIELD_ABSENT_CONFIRMED' && <Button variant="secondary" className="ml-2 !px-2 !py-0.5" disabled={busy} onClick={() => void act(() => revokeFieldAbsence(token, chequeId, s.fieldClass))}>Revoke</Button>}
              {noteFor === s.fieldClass && (
                <span className="ml-2 inline-flex gap-2">
                  <input aria-label={`Reason for ${s.fieldClass}`} value={note} onChange={(e) => setNote(e.target.value)} placeholder="Why this field is not on the cheque (5-500 characters, no personal data)" className="w-96 rounded-sm border border-border px-2 py-0.5" />
                  <Button className="!px-2 !py-0.5" disabled={busy || note.trim().length < 5} onClick={() => void act(() => confirmFieldAbsence(token, chequeId, s.fieldClass, note.trim()))}>Save</Button>
                </span>
              )}
            </li>
          ))}
        </ul>
      )}
      {error && <p role="alert" className="text-danger">{error}</p>}
    </section>
  )
}
