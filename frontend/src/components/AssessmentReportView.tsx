import { useCallback, useEffect, useState } from 'react'
import { FileText } from 'lucide-react'
import { Button } from './ui/Button'
import { formatDateTime } from '../lib/datetime'
import { getAssessmentReport, listAssessmentReports, submitAssessmentReport, type AssessmentReportFull, type ReportSummary } from '../lib/api'

const badge = (s?: string) => (s === 'SUFFICIENT_FUNDS' || s === 'MATCH' || s === 'COMPLETED' ? 'bg-success-bg text-success' : s === 'INSUFFICIENT_FUNDS' || s === 'MISMATCH' ? 'bg-warning-bg text-warning' : 'bg-surface-subtle text-text-secondary')
const Pill = ({ s }: { s?: string }) => <span className={`rounded-pill px-2 py-0.5 text-xs font-semibold ${badge(s)}`}>{(s ?? 'UNAVAILABLE').replace(/_/g, ' ')}</span>

/* eslint-disable @typescript-eslint/no-explicit-any */
function Report({ r }: { r: any }) {
  const five: any[] = Array.isArray(r.validation?.fiveRules) ? r.validation.fiveRules : []
  const mods: any[] = r.fraud?.modules ?? []
  const fl: any[] = r.fraud?.findings ?? []
  const ocrFields = Object.entries<any>(r.ocr?.fields ?? {})
  return (
    <div className="space-y-4 text-sm">
      <p className="text-xs text-text-secondary">{r.notice}</p>
      <section><h4 className="font-semibold">OCR extraction</h4>
        {ocrFields.length === 0 ? <p className="text-text-secondary">No OCR fields recorded.</p> : (
          <table className="w-full text-xs"><tbody>{ocrFields.map(([k, f]) => <tr key={k} className="border-b border-border"><td className="py-1 pr-3 text-text-secondary">{k}</td><td className="pr-3 font-medium">{f?.value ?? 'not read'}</td><td className="text-text-secondary">{f?.confidence != null ? `confidence ${Number(f.confidence).toFixed(2)}` : ''}</td></tr>)}</tbody></table>)}
      </section>
      <section><h4 className="font-semibold">Validation (five rules)</h4>
        {five.length === 0 ? <p className="text-text-secondary">Validation was not run when this report was submitted.</p> : (
          <ul className="space-y-1">{five.map((x) => <li key={x.code} className="flex flex-wrap items-start gap-2"><Pill s={x.result} /><span><span className="font-medium">{x.field}</span> · extracted {x.extracted ?? 'not read'} · reference {x.reference ?? 'none'}<span className="block text-xs text-text-secondary">{x.explanation}</span></span></li>)}</ul>)}
      </section>
      <section><h4 className="font-semibold">Fraud detection</h4>
        {r.fraud?.status === 'NOT_RUN' || r.fraud?.status === 'UNAVAILABLE' ? <p className="text-text-secondary">Fraud checks: {r.fraud.status === 'NOT_RUN' ? 'not run' : 'unavailable'} when submitted.</p> : (
          <ul className="space-y-1">
            {mods.map((m) => <li key={m.module}><span className="font-medium">{m.module}</span> · <Pill s={m.status} /> {m.reasonCode ? <span className="text-xs text-text-secondary">{String(m.reasonCode).replace(/_/g, ' ').toLowerCase()}</span> : null}</li>)}
            {fl.map((f, i) => <li key={i} className="text-xs text-text-secondary">{f.module}: {String(f.code).replace(/_/g, ' ').toLowerCase()}{f.strength ? ` (${String(f.strength).toLowerCase()})` : ''}</li>)}
          </ul>)}
        <p className="mt-1">Unusual Patterns: <Pill s="IDLE" /> <span className="text-xs text-text-secondary">{r.unusualPatterns?.note}</span></p>
      </section>
      <section><h4 className="font-semibold">Signature</h4>
        <p>Cheque number {r.signature?.ocrChequeNumber ?? 'not read'} · reference {r.signature?.reference?.chequeNumber ?? 'none'} · comparison <Pill s={r.signature?.comparison?.status ?? r.signature?.status} />{r.signature?.comparison?.similarityPercent != null ? ` ${Math.round(r.signature.comparison.similarityPercent)}%` : ''}</p>
        <div className="mt-1 flex gap-3">{r.signature?.extraction?.image && <img src={r.signature.extraction.image} alt="Signature from the cheque" className="h-16 rounded border border-border bg-white" />}{r.signature?.reference?.image && <img src={r.signature.reference.image} alt="Reference signature" className="h-16 rounded border border-border bg-white" />}</div>
        <p className="mt-1 text-xs text-text-secondary">A same-cheque reference does not independently verify the account holder's identity. {r.signature?.reason ? `Unavailable: ${r.signature.reason}.` : ''}</p>
      </section>
      <section><h4 className="font-semibold">Funds availability</h4>
        <p><Pill s={r.fundsAvailability?.status} /> amount {r.fundsAvailability?.chequeAmount ?? 'n/a'} · mock balance {r.fundsAvailability?.availableBalance ?? 'n/a'}{r.fundsAvailability?.shortfall != null ? ` · shortfall ${r.fundsAvailability.shortfall}` : ''}</p>
        <p className="text-xs text-text-secondary">{r.fundsAvailability?.notice}</p>
      </section>
      {(r.warnings ?? []).length > 0 && <section><h4 className="font-semibold">Warnings and inconclusive findings</h4><ul className="list-disc pl-5 text-xs text-warning">{r.warnings.map((w: string) => <li key={w}>{w.replace(/_/g, ' ').toLowerCase()}</li>)}</ul></section>}
      {r.operatorComment && <section><h4 className="font-semibold">Operator comment</h4><p>{r.operatorComment}</p></section>}
    </div>
  )
}

/** The stored Operator report, exactly as submitted. Reviewer and Admin read the same snapshot (the backend serves one stored version, never a recomputation). */
export function AssessmentReportView({ chequeId, token }: { chequeId: string; token: string }) {
  const [list, setList] = useState<ReportSummary[] | null>(null)
  const [full, setFull] = useState<AssessmentReportFull | null>(null)
  const [error, setError] = useState<string | null>(null)
  useEffect(() => {
    let alive = true
    listAssessmentReports(token, chequeId).then(async (l) => { if (!alive) return; setList(l); if (l.length) setFull(await getAssessmentReport(token, chequeId, l[0].version)) }).catch((e) => alive && setError(e instanceof Error ? e.message : 'Could not load the report.'))
    return () => { alive = false }
  }, [token, chequeId])
  const open = async (v: number) => { try { setFull(await getAssessmentReport(token, chequeId, v)) } catch (e) { setError(e instanceof Error ? e.message : 'Could not load the report.') } }
  return (
    <section aria-label="Operator assessment report" className="mb-4 rounded-md border border-border p-4">
      <h3 className="mb-2 flex items-center gap-2 text-base font-semibold"><FileText className="h-4 w-4" aria-hidden="true" /> Operator assessment report</h3>
      {error && <p role="alert" className="text-sm text-danger">{error}</p>}
      {list && list.length === 0 && <p className="text-sm text-text-secondary">The operator has not submitted a report for this cheque.</p>}
      {list && list.length > 1 && <p className="mb-2 text-xs">Versions: {list.map((x) => <button key={x.version} type="button" onClick={() => void open(x.version)} className={`mr-2 underline ${full?.summary.version === x.version ? 'font-semibold' : ''}`}>v{x.version}</button>)}</p>}
      {full && <><p className="mb-2 text-xs text-text-secondary">Version {full.summary.version} · submitted by {full.summary.submittedBy} · {formatDateTime(full.summary.submittedAt)}</p><Report r={full.report} /></>}
    </section>
  )
}

/** Operator: submit the complete assessment as a new immutable version. */
export function SubmitAssessmentReport({ chequeId, token }: { chequeId: string; token: string }) {
  const [comment, setComment] = useState('')
  const [busy, setBusy] = useState(false)
  const [done, setDone] = useState<ReportSummary | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [key, setKey] = useState(0)
  const submit = useCallback(async () => {
    setBusy(true); setError(null)
    try { setDone(await submitAssessmentReport(token, chequeId, comment)); setKey((k) => k + 1) } catch (e) { setError(e instanceof Error ? e.message : 'Could not submit the report.') } finally { setBusy(false) }
  }, [token, chequeId, comment])
  return (
    <section aria-label="Submit assessment report" className="mt-4 rounded-md border border-border p-4">
      <h3 className="text-base font-semibold">Submit assessment report to the Reviewer</h3>
      <p className="mb-2 text-xs text-text-secondary">Stores a snapshot of the OCR result, the five validation rules, fraud detection, signature check and funds availability. Anything not run or unavailable is recorded as such. Submitting again creates a new version.</p>
      <textarea aria-label="Operator comment" value={comment} onChange={(e) => setComment(e.target.value)} maxLength={2000} rows={2} placeholder="Comment for the reviewer (optional)" className="mb-2 w-full rounded-sm border border-border p-2 text-sm" />
      <Button onClick={() => void submit()} loading={busy}>Generate and submit report</Button>
      {error && <p role="alert" className="mt-2 text-sm text-danger">{error}</p>}
      {done && <p className="mt-2 text-sm text-success">Report version {done.version} submitted and linked to review case {done.caseId?.slice(0, 8) ?? 'n/a'}.</p>}
      <div className="mt-3"><AssessmentReportView key={key} chequeId={chequeId} token={token} /></div>
    </section>
  )
}
