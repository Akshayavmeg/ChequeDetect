import { useCallback, useEffect, useRef, useState } from 'react'
import { AlertCircle, ScanSearch } from 'lucide-react'
import { Button } from './ui/Button'
import {
  ApiError,
  getConfirmations,
  getEnhance,
  getEnhanceStatus,
  runEnhance,
  selectEnhancePayee,
  type EnhanceCandidate,
  type EnhanceRun,
} from '../lib/api'

const MODEL: Record<string, string> = { v5: 'PP-OCRv5', v6: 'PP-OCRv6 Small' }
const REASON_TEXT: Record<string, string> = {
  NO_CANDIDATES: 'No text was found in the expected handwritten region.',
  BELOW_EVIDENCE_THRESHOLD: 'The best candidate has too little supporting evidence.',
  INSUFFICIENT_INDEPENDENT_SUPPORT: 'The best candidate was read only once (one model, one image).',
  AMBIGUOUS_TOP_CANDIDATES: 'Two or more different candidates are about equally supported.',
  PRINTED_TEXT_OR_REGION_CONTAMINATION: 'The best candidate may include printed cheque text or lie outside the expected region.',
  NO_ANCHOR_FOUND: 'No printed "Pay" / "or Bearer" label was found, so the position of the payee is unknown.',
}
const ANCHOR_TEXT: Record<string, string> = {
  BOTH_ANCHORS: 'Both the Pay and the Bearer/Order labels were found; the payee region lies between them.',
  PAY_ONLY: 'Only the Pay label was found; the region is to its right.',
  BEARER_ONLY: 'Only the Bearer/Order label was found; the region is to its left.',
  MERGED_LINE: 'The labels were read on the same line as the name.',
  NONE: 'No label was found; a general body area was searched.',
}
const FACTOR_LABEL: Record<string, string> = {
  anchorRelation: 'Position relative to the Pay / Bearer labels',
  regionMembership: 'Inside the expected handwritten region',
  textQuality: 'Text length and character quality',
  modelConfidence: 'Within-model confidence rank (never compared across models)',
  modelAgreement: 'PP-OCRv5 and PP-OCRv6 agree',
  variantConsistency: 'Same text across image variants',
}

interface Props {
  chequeId: string
  token: string
  canWrite: boolean
  /** called after the operator's payee was saved, so the confirmation list and validation refresh */
  onChanged: () => void
  /** polling interval while a run is in progress (a slow run can outlast the proxy timeout) */
  pollMs?: number
}

/**
 * EXPERIMENTAL ranked payee candidates (anchor-based) with optional image variants and a Tesseract printed-field fallback. Rendered only when the backend flag is on.
 * Nothing is selected for the operator: the ranking score is an ordering aid (not a probability), confidence is shown per model and never compared across models, and a payee
 * is only saved when the operator presses "Use as payee" (through the existing confirmation workflow, which keeps the original readings).
 */
export function EnhancementPanel({ chequeId, token, canWrite, onChanged, pollMs = 4000 }: Props) {
  const [enabled, setEnabled] = useState(false)
  const [run, setRun] = useState<EnhanceRun | null>(null)
  const [version, setVersion] = useState(0)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState<string | null>(null)
  const [waiting, setWaiting] = useState(false)
  const alive = useRef(true)

  const load = useCallback(async () => {
    try {
      const r = await getEnhance(token, chequeId)
      if (!alive.current) return r
      setRun(r)
      if (r.status === 'COMPLETED') {
        const c = await getConfirmations(token, chequeId)
        if (alive.current) setVersion(c.fields.find((f) => f.field === 'PAYEE_NAME')?.current?.version ?? 0)
      }
      return r
    } catch (e) {
      if (alive.current) setError(e instanceof Error ? e.message : 'Could not load the enhancement result.')
      return null
    }
  }, [token, chequeId])

  useEffect(() => {
    alive.current = true
    getEnhanceStatus(token)
      .then((s) => {
        if (!alive.current || !s.enabled) return
        setEnabled(true)
        void load()
      })
      .catch(() => undefined) // the flag could not be read: the experimental panel stays hidden and the standard screen is unaffected
    return () => {
      alive.current = false
    }
  }, [token, load])

  async function start() {
    setBusy('run')
    setError(null)
    const before = run?.runId ?? null
    try {
      setRun(await runEnhance(token, chequeId))
      await load()
    } catch (e) {
      // A multi-variant run can outlast the web proxy's timeout while the server still finishes and stores it: wait for the stored result instead of giving up.
      setWaiting(true)
      for (let i = 0; i < 225 && alive.current; i++) {
        await new Promise((r) => setTimeout(r, pollMs))
        const r = await load()
        if (r && r.status !== 'RUNNING' && (r.runId !== before || r.status === 'FAILED')) break
      }
      if (alive.current) {
        setWaiting(false)
        setError((e instanceof Error ? e.message : 'The run did not return in time.') + ' The latest stored result is shown below if the run finished.')
      }
    } finally {
      if (alive.current) setBusy(null)
    }
  }

  async function use(c: EnhanceCandidate) {
    if (!run?.runId) return
    setBusy(`use${c.rank}`)
    setError(null)
    try {
      await selectEnhancePayee(token, chequeId, { runId: run.runId, rank: c.rank, expectedVersion: version })
      await load()
      onChanged()
    } catch (e) {
      if (e instanceof ApiError && e.status === 409) {
        setError(`${e.message} The latest values were reloaded.`)
        await load()
      } else {
        setError(e instanceof Error ? e.message : 'Could not save the selected payee.')
      }
    } finally {
      setBusy(null)
    }
  }

  if (!enabled) return null
  const r = run?.status === 'COMPLETED' ? run.result : null
  return (
    <section aria-label="Experimental payee candidates" className="cd-panel border-dashed border-secondary bg-accent-light/40">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div>
          <h3 className="flex items-center gap-2 text-base font-semibold text-text-primary">
            <ScanSearch className="h-4 w-4" aria-hidden="true" /> Experimental payee candidates
            <span className="rounded-pill bg-warning-bg px-2.5 py-0.5 text-xs font-medium text-warning">Experimental</span>
          </h3>
          <p className="text-xs text-text-secondary">
            Candidates are found between the printed Pay / Bearer labels and ranked by a documented score. The score only orders them for you: it is not a probability of being correct,
            and nothing is chosen until you choose it. Handwriting readings from either model can be wrong.
          </p>
        </div>
        {canWrite && (
          <Button variant="secondary" className="!px-3 !py-1.5" loading={busy === 'run'} onClick={() => void start()}>
            {r ? 'Run enhancement again' : 'Run enhancement'}
          </Button>
        )}
      </div>

      {waiting && <p role="status" className="text-sm text-text-secondary">Still working. A run with several image variants can take a few minutes; this page keeps checking.</p>}
      {error && (
        <div role="alert" className="flex items-start gap-2 rounded-md bg-danger-bg px-4 py-3 text-sm text-danger">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{error}</span>
        </div>
      )}
      {run?.status === 'NOT_RUN' && <p className="text-sm text-text-secondary">The enhancement has not been run for this cheque yet.</p>}
      {run?.status === 'RUNNING' && <p role="status" className="text-sm text-text-secondary">A run is in progress…</p>}
      {run?.status === 'FAILED' && <p role="status" className="text-sm text-danger">The last enhancement run failed ({run.errorCode}). The standard reading above is unaffected.</p>}

      {r && run && (
        <>
          <div role="status" className={`rounded-md px-4 py-3 text-sm ${r.payee.decision === 'RANKED' ? 'bg-accent-light text-text-primary' : 'bg-warning-bg text-warning'}`}>
            <p className="font-semibold">{r.payee.decision === 'RANKED' ? 'Ranked candidates (review before use)' : 'Needs manual review'}</p>
            {r.payee.reasons.length > 0 && (
              <ul className="mt-1 list-disc space-y-0.5 pl-5">
                {r.payee.reasons.map((c) => <li key={c}>{REASON_TEXT[c] ?? c}</li>)}
              </ul>
            )}
            <p className="mt-1 text-xs">{ANCHOR_TEXT[r.payee.anchors.state] ?? r.payee.anchors.state}</p>
          </div>

          {r.payee.candidates.length === 0 && <p className="text-sm text-text-secondary">No candidate to show. Enter the payee in the confirmation list above.</p>}
          <ol className="space-y-2">
            {r.payee.candidates.map((c) => (
              <li key={c.rank} data-rank={c.rank} className="rounded-md border border-border p-3 text-sm">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <p>
                    <span className="mr-2 text-xs text-text-secondary">#{c.rank}</span>
                    <strong className="font-semibold text-text-primary">{c.text}</strong>
                  </p>
                  <div className="flex items-center gap-2">
                    <span className="text-xs text-text-secondary">Ranking score {c.rankingScore.toFixed(2)} (not a probability)</span>
                    {canWrite && (
                      <Button variant="secondary" className="!px-2 !py-1 !text-xs" aria-label={`Use candidate ${c.rank} as payee`} loading={busy === `use${c.rank}`} disabled={busy !== null} onClick={() => void use(c)}>
                        Use as payee
                      </Button>
                    )}
                  </div>
                </div>
                <p className="mt-1 text-xs text-text-secondary">
                  Read by {[...new Set(c.supports.map((s) => `${MODEL[s.model]} (${s.variant})`))].join(', ')}
                </p>
                <details className="mt-1 text-xs text-text-secondary">
                  <summary className="cursor-pointer">Why this ranking</summary>
                  <ul className="mt-1 list-disc space-y-0.5 pl-5">{c.reasons.map((x) => <li key={x}>{x}</li>)}</ul>
                  <table className="mt-2 w-full text-left">
                    <tbody>
                      {Object.entries(c.factors).map(([k, v]) => (
                        <tr key={k}><td className="pr-2">{FACTOR_LABEL[k] ?? k}</td><td>{v.toFixed(2)}</td></tr>
                      ))}
                    </tbody>
                  </table>
                  {c.factorsNotAssessed.length > 0 && <p className="mt-1">Not assessed: {c.factorsNotAssessed.map((k) => FACTOR_LABEL[k] ?? k).join('; ')}</p>}
                  {c.penalties.length > 0 && <p className="mt-1">Penalties (−{c.penalty.toFixed(2)}): {c.penalties.join('; ')}</p>}
                  <p className="mt-2 font-medium">Raw readings (each model&apos;s confidence is on its own scale):</p>
                  <ul className="list-disc pl-5">
                    {c.supports.map((s, i) => (
                      <li key={i}>{MODEL[s.model]} · {s.variant}: “{s.text}” ({Math.round(s.modelConfidence * 100)}% by this model) at [{s.bbox.join(', ')}]</li>
                    ))}
                  </ul>
                </details>
              </li>
            ))}
          </ol>

          <details className="text-xs text-text-secondary">
            <summary className="cursor-pointer">Image variants used ({r.variants.filter((v) => v.used).length} of {r.variants.length})</summary>
            <table className="mt-1 w-full text-left">
              <thead><tr><th className="pr-2">Variant</th><th className="pr-2">Used</th><th className="pr-2">Handwriting kept</th><th>Note</th></tr></thead>
              <tbody>
                {r.variants.map((v) => (
                  <tr key={v.name}><td className="pr-2">{v.name}</td><td className="pr-2">{v.used ? 'yes' : 'no'}</td><td className="pr-2">{Math.round(v.inkRetention * 100)}%</td><td>{v.rejected ? 'excluded: possible loss of handwriting strokes' : v.note ?? ''}</td></tr>
                ))}
              </tbody>
            </table>
            <p className="mt-1">Preprocessed copies are separate; the original cheque image is never changed.</p>
          </details>

          <details className="text-xs text-text-secondary">
            <summary className="cursor-pointer">Tesseract printed-field fallback ({r.tesseract.invoked ? 'ran' : 'not used'})</summary>
            {!r.tesseract.invoked && <p className="mt-1">Not used: {r.tesseract.skipped ?? 'no reason recorded'}.</p>}
            {r.tesseract.invoked && r.tesseract.fields && (
              <div className="mt-1 space-y-1">
                <p>{r.tesseract.version}. {r.tesseract.confidenceScale} It is a separate reading, not merged with either PaddleOCR model, and is not assumed to be better.</p>
                <ul className="list-disc pl-5">
                  {Object.entries(r.tesseract.fields).map(([k, f]) => (
                    <li key={k}>{k}: {f.value ?? 'nothing read'}{f.confidence != null ? ` (${Math.round(f.confidence * 100)}% by Tesseract)` : ''}{f.agreesWith?.length ? ` · agrees with ${f.agreesWith.map((m) => MODEL[m]).join(' and ')}` : ''} · triggered by {r.tesseract.reasons[k]?.join(', ')}</li>
                  ))}
                </ul>
              </div>
            )}
          </details>
        </>
      )}
    </section>
  )
}
