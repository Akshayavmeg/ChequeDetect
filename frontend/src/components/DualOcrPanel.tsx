import { useCallback, useEffect, useMemo, useState } from 'react'
import { AlertCircle, FlaskConical } from 'lucide-react'
import { Button } from './ui/Button'
import { ChequeImageViewer, LABELS, type ImageState } from './ChequeImageViewer'
import { locateFields, type PageSize } from '../lib/fieldLocator'
import {
  ApiError,
  OCR_FIELD_KEYS,
  getConfirmations,
  getDualOcr,
  getDualOcrStatus,
  runDualOcr,
  selectDualOcr,
  type ConfirmFieldName,
  type DualOcrRun,
  type DualOcrSide,
  type DualOcrSource,
  type OcrField,
  type OcrFieldKey,
} from '../lib/api'

/** The four fields the operator can confirm in the existing workflow, and the OCR field each one is read from. */
const PICKABLE: Partial<Record<OcrFieldKey, ConfirmFieldName>> = {
  accountNumber: 'ACCOUNT_NUMBER',
  payeeName: 'PAYEE_NAME',
  chequeDate: 'CHEQUE_DATE',
  amountNumeric: 'AMOUNT',
  amountWords: 'AMOUNT_WORDS',
  bankName: 'BANK_NAME',
  chequeNumber: 'CHEQUE_NUMBER',
  ifsc: 'IFSC',
}

const BASELINE_LABEL = 'PP-OCRv5 Mobile (baseline)'
const CANDIDATE_LABEL = 'PP-OCRv6 Small (experimental)'

type Agreement = 'AGREE' | 'DIFFER' | 'ONE_MISSING' | 'NEITHER'
const AGREEMENT_TEXT: Record<Agreement, string> = { AGREE: 'Agree', DIFFER: 'Differ', ONE_MISSING: 'Only one model read a value', NEITHER: 'Neither read a value' }

const norm = (v: string) => v.trim().replace(/\s+/g, ' ').toLowerCase()
function agreement(a: OcrField, b: OcrField): Agreement {
  const x = a.status === 'DETECTED' ? a.value : null
  const y = b.status === 'DETECTED' ? b.value : null
  if (x == null && y == null) return 'NEITHER'
  if (x == null || y == null) return 'ONE_MISSING'
  return norm(x) === norm(y) ? 'AGREE' : 'DIFFER'
}
const pct = (c: number | null) => (c == null ? '' : ` (${Math.round(c * 100)}%)`)
const cell = (f: OcrField) => (f.status === 'DETECTED' && f.value != null ? `${f.value}${pct(f.confidence)}` : 'nothing read')

interface Props {
  chequeId: string
  token: string
  canWrite: boolean
  /** called after an operator's value was saved, so the confirmation list and validation refresh */
  onChanged: () => void
}

/**
 * EXPERIMENTAL side-by-side comparison of two recognisers on the same detections. It only renders when the backend feature flag is on.
 * Nothing is chosen for the operator: no model is preferred, confidence is shown but never used to pick or order anything, and a value is only saved
 * when the operator presses a button for it (through the existing confirmation workflow, which keeps the original readings).
 */
export function DualOcrPanel({ chequeId, token, canWrite, onChanged }: Props) {
  const [enabled, setEnabled] = useState(false)
  const [run, setRun] = useState<DualOcrRun | null>(null)
  const [versions, setVersions] = useState<Partial<Record<ConfirmFieldName, number>>>({})
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState<string | null>(null)
  const [editing, setEditing] = useState<OcrFieldKey | null>(null)
  const [draft, setDraft] = useState('')
  const [showImage, setShowImage] = useState(false)
  const [regionsFrom, setRegionsFrom] = useState<'baseline' | 'candidate'>('baseline')
  const [pageSize, setPageSize] = useState<PageSize | null>(null)
  const [active, setActive] = useState<OcrFieldKey | null>(null)

  const load = useCallback(async () => {
    try {
      const r = await getDualOcr(token, chequeId)
      setRun(r)
      if (r.status === 'COMPLETED') {
        const c = await getConfirmations(token, chequeId)
        setVersions(Object.fromEntries(c.fields.map((f) => [f.field, f.current?.version ?? 0])))
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not load the comparison.')
    }
  }, [token, chequeId])

  useEffect(() => {
    let alive = true
    getDualOcrStatus(token)
      .then((s) => {
        if (!alive || !s.enabled) return
        setEnabled(true)
        void load()
      })
      .catch(() => undefined) // the flag could not be read: the experimental panel stays hidden and the standard screen is unaffected
    return () => {
      alive = false
    }
  }, [token, load])

  const side: DualOcrSide | null = run?.status === 'COMPLETED' ? (regionsFrom === 'baseline' ? run.baseline : run.candidate) : null
  const locations = useMemo(() => (side ? locateFields(side.extraction, pageSize) : null), [side, pageSize])

  if (!enabled) return null

  async function start() {
    setBusy('run')
    setError(null)
    try {
      setRun(await runDualOcr(token, chequeId))
      await load()
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not run the comparison.')
      await load() // a slow run can outlast the proxy timeout while the server still finishes and stores it: show whatever was stored
    } finally {
      setBusy(null)
    }
  }

  async function pick(key: OcrFieldKey, source: DualOcrSource, value?: string) {
    const field = PICKABLE[key]
    if (!field || !run?.runId) return
    setBusy(`${key}:${source}`)
    setError(null)
    try {
      await selectDualOcr(token, chequeId, { runId: run.runId, field, source, value, expectedVersion: versions[field] ?? 0 })
      setEditing(null)
      setDraft('')
      await load()
      onChanged()
    } catch (e) {
      if (e instanceof ApiError && e.status === 409) {
        setError(`${e.message} The latest values were reloaded.`)
        await load()
      } else {
        setError(e instanceof Error ? e.message : 'Could not save the selected value.')
      }
    } finally {
      setBusy(null)
    }
  }

  const done = run?.status === 'COMPLETED' && run.baseline && run.candidate
  return (
    <section aria-label="Experimental Dual-OCR comparison" className="cd-panel border-dashed border-secondary bg-accent-light/40">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div>
          <h3 className="flex items-center gap-2 text-base font-semibold text-text-primary">
            <FlaskConical className="h-4 w-4" aria-hidden="true" /> Experimental Dual-OCR comparison
            <span className="rounded-pill bg-warning-bg px-2.5 py-0.5 text-xs font-medium text-warning">Experimental</span>
          </h3>
          <p className="text-xs text-text-secondary">
            Two readers look at the same detected text lines. Neither reading is verified. Confidence is each model&apos;s own score: it is not comparable between
            models, and a higher number does not mean a more correct reading. Nothing is chosen until you choose it.
            Use it when PaddleOCR left important fields empty or you are not satisfied with a value; the PaddleOCR result above is never replaced.
          </p>
        </div>
        {canWrite && (
          <Button variant="secondary" className="!px-3 !py-1.5" loading={busy === 'run'} onClick={() => void start()}>
            {busy === 'run' ? 'Running Dual-OCR…' : done ? 'Use Dual-OCR for Extraction again' : 'Use Dual-OCR for Extraction'}
          </Button>
        )}
      </div>

      {error && (
        <div role="alert" className="flex items-start gap-2 rounded-md bg-danger-bg px-4 py-3 text-sm text-danger">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{error}</span>
        </div>
      )}
      {run?.status === 'NOT_RUN' && <p className="text-sm text-text-secondary">No comparison has been run for this cheque yet.</p>}
      {run?.status === 'FAILED' && <p role="status" className="text-sm text-danger">The last comparison failed ({run.errorCode}). The standard reading above is unaffected.</p>}

      {done && run.baseline && run.candidate && (
        <>
          <div className="overflow-x-auto rounded-md border border-border">
            <table className="w-full text-left text-sm">
              <thead className="bg-surface-subtle text-xs text-text-secondary">
                <tr>
                  <th className="px-3 py-2">Field</th>
                  <th className="px-3 py-2">{BASELINE_LABEL}</th>
                  <th className="px-3 py-2">{CANDIDATE_LABEL}</th>
                  <th className="px-3 py-2">Comparison</th>
                  <th className="px-3 py-2">Your choice</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {OCR_FIELD_KEYS.map((key) => {
                  const a = run.baseline!.extraction.fields[key]
                  const b = run.candidate!.extraction.fields[key]
                  const field = PICKABLE[key]
                  const chosen = run.selections.filter((s) => s.field === field).at(-1)
                  const label = LABELS[key]
                  return (
                    <tr key={key} data-field={key} onMouseEnter={() => setActive(key)} onMouseLeave={() => setActive(null)}>
                      <td className="px-3 py-2 font-medium">{label}</td>
                      <td className="px-3 py-2" data-model="baseline">{cell(a)}</td>
                      <td className="px-3 py-2" data-model="candidate">{cell(b)}</td>
                      <td className="px-3 py-2">{AGREEMENT_TEXT[agreement(a, b)]}</td>
                      <td className="space-y-1 px-3 py-2">
                        {field ? (
                          <>
                            {chosen && <p className="text-xs text-text-secondary">Chosen: {chosen.source === 'MANUAL' ? 'typed by you' : chosen.source === 'BASELINE' ? 'PP-OCRv5' : 'PP-OCRv6 Small'}</p>}
                            {canWrite && editing !== key && (
                              <div className="flex flex-wrap gap-1">
                                <Button variant="secondary" className="!px-2 !py-1 !text-xs" aria-label={`Use PP-OCRv5 value for ${label}`} disabled={a.status !== 'DETECTED' || busy !== null} loading={busy === `${key}:BASELINE`} onClick={() => void pick(key, 'BASELINE')}>
                                  Use PP-OCRv5
                                </Button>
                                <Button variant="secondary" className="!px-2 !py-1 !text-xs" aria-label={`Use PP-OCRv6 Small value for ${label}`} disabled={b.status !== 'DETECTED' || busy !== null} loading={busy === `${key}:CANDIDATE`} onClick={() => void pick(key, 'CANDIDATE')}>
                                  Use PP-OCRv6 Small
                                </Button>
                                <Button variant="secondary" className="!px-2 !py-1 !text-xs" aria-label={`Enter ${label} manually`} disabled={busy !== null} onClick={() => { setEditing(key); setDraft('') }}>
                                  Enter manually
                                </Button>
                              </div>
                            )}
                            {canWrite && editing === key && (
                              <form className="flex flex-wrap gap-1" onSubmit={(e) => { e.preventDefault(); void pick(key, 'MANUAL', draft) }}>
                                <input aria-label={`${label} value`} value={draft} onChange={(e) => setDraft(e.target.value)} autoFocus className="min-w-0 flex-1 rounded-sm border border-border px-2 py-1 text-sm" />
                                <Button type="submit" className="!px-2 !py-1 !text-xs" loading={busy === `${key}:MANUAL`} disabled={draft.trim() === ''}>Save</Button>
                                <Button type="button" variant="secondary" className="!px-2 !py-1 !text-xs" onClick={() => setEditing(null)}>Cancel</Button>
                              </form>
                            )}
                          </>
                        ) : (
                          <span className="text-xs text-text-secondary">Not confirmed here</span>
                        )}
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
          <p className="text-xs text-text-secondary">
            Run {run.runNumber}. Baseline: {run.baseline.model.recogniser}, weights {run.baseline.model.recogniserSha256.slice(0, 12)}. Experimental: {run.candidate.model.recogniser}, weights{' '}
            {run.candidate.model.recogniserSha256.slice(0, 12)}. Detector for both: {run.baseline.model.detector}. A choice is saved through the confirmation workflow above, and both original
            readings are kept.
          </p>

          <div className="space-y-2">
            <div className="flex flex-wrap items-center gap-2">
              <Button variant="secondary" className="!px-3 !py-1.5" onClick={() => setShowImage((v) => !v)}>
                {showImage ? 'Hide cheque and regions' : 'Show cheque and regions'}
              </Button>
              {showImage && (
                <label className="flex items-center gap-2 text-xs text-text-secondary">
                  Outline regions read by
                  <select aria-label="Regions read by" value={regionsFrom} onChange={(e) => setRegionsFrom(e.target.value as 'baseline' | 'candidate')} className="rounded-sm border border-border px-2 py-1 text-sm">
                    <option value="baseline">{BASELINE_LABEL}</option>
                    <option value="candidate">{CANDIDATE_LABEL}</option>
                  </select>
                </label>
              )}
            </div>
            {showImage && side && locations && (
              <ChequeImageViewer chequeId={chequeId} token={token} result={side.extraction} locations={locations} activeField={active} onImageState={(_s: ImageState, size: PageSize | null) => setPageSize(size)} />
            )}
            {showImage && <p className="text-xs text-text-secondary">Both models read the same text lines, so the outlines are the same places; only the highlighted fields can differ.</p>}
          </div>
        </>
      )}
    </section>
  )
}
