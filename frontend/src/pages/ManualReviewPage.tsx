import { AssessmentReportView } from '../components/AssessmentReportView'
import { useCallback, useEffect, useState } from 'react'
import { ClipboardCheck, Search } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { Button } from '../components/ui/Button'
import { Card, CardHeader } from '../components/ui/Card'
import { EmptyState } from '../components/ui/EmptyState'
import { LoadingState } from '../components/ui/LoadingState'
import { ErrorBanner, PageHeader } from '../components/ui/PageHeader'
import { canAssignReviewCases, canWorkReviewCases } from '../lib/permissions'
import { formatDateTime } from '../lib/datetime'
import {
  ApiError,
  addReviewNote,
  assignReviewCase,
  claimReviewCase,
  completeReviewCase,
  disputeReviewField,
  fetchChequeImage,
  getReviewCase,
  listReviewCases,
  listReviewSuggestions,
  openReviewCase,
  releaseReviewCase,
  resolveReviewDispute,
  type ReviewCaseDetail,
  type ReviewCaseSummary,
  type ReviewOutcome,
  type ReviewStatus,
  type ReviewSuggestion,
} from '../lib/api'

const TABS: { id: ReviewStatus | 'SUGGESTED'; label: string }[] = [
  { id: 'PENDING', label: 'Pending' },
  { id: 'IN_REVIEW', label: 'In review' },
  { id: 'COMPLETED', label: 'Completed' },
  { id: 'SUGGESTED', label: 'Suggested' },
]
const OUTCOMES: { id: ReviewOutcome; label: string }[] = [
  { id: 'REVIEWED_NO_CONCERN', label: 'Reviewed: no concern identified (my assessment)' },
  { id: 'CONCERN_RECORDED', label: 'Concern recorded' },
  { id: 'ESCALATED', label: 'Forward to Admin (escalate)' },
  { id: 'RETURNED_FOR_CORRECTION', label: 'Return to the operator for correction (a comment is required)' },
  { id: 'UNRESOLVED_DISPUTED', label: 'Unresolved: a field is disputed' },
]
const FIELDS = ['bank_name', 'cheque_number', 'date', 'payee', 'amount_figures', 'amount_words', 'ifsc', 'account_number']
const DISPUTE_REASONS = ['OCR_DISAGREEMENT', 'DETECTION_MISSED', 'ILLEGIBLE', 'VALUE_MISMATCH', 'OTHER']
const BLOCKER_TEXT: Record<string, string> = {
  VALIDATION_NOT_RUN: 'Validation has not been run.',
  VALIDATION_NOT_COMPLETED: 'The latest validation did not complete.',
  VALIDATION_STALE: 'The validation is out of date (a value changed after it ran).',
  VALIDATION_CRITICAL_FAILURE: 'Validation found a critical failure.',
  CONFIRMATIONS_MISSING: 'Some required operator confirmations are missing.',
  OPEN_FIELD_DISPUTES: 'A field is still disputed.',
  DECISION_STALE: 'The risk recommendation is out of date.',
}
const STATE_TEXT: Record<string, string> = {
  DETECTED: 'Found by the detector',
  NOT_DETECTED_NEEDS_REVIEW: 'Not detected: needs review (this is NOT proof the field is absent)',
  FIELD_ABSENT_CONFIRMED: 'Absence confirmed by an operator',
}

function CaseImage({ chequeId, token, detail }: { chequeId: string; token: string; detail: ReviewCaseDetail }) {
  const [url, setUrl] = useState<string | null>(null)
  const [failed, setFailed] = useState(false)
  useEffect(() => {
    let alive = true, made: string | null = null
    fetchChequeImage(token, chequeId).then((b) => { if (!alive) return; if (b.type.startsWith('image/')) { made = URL.createObjectURL(b); setUrl(made) } else setFailed(true) }).catch(() => alive && setFailed(true))
    return () => { alive = false; if (made) URL.revokeObjectURL(made) }
  }, [chequeId, token])
  const fd = detail.fieldDetection?.result
  if (failed) return <p className="text-sm text-text-secondary">The original cheque cannot be previewed here (for example a PDF). The original file is unchanged.</p>
  if (!url) return <p className="text-sm text-text-secondary">Loading the original cheque image…</p>
  return (
    <div className="relative inline-block max-w-full">
      <img src={url} alt="Original cheque (unchanged)" className="block max-w-full" />
      {fd && (
        <svg aria-label="Detected field regions" viewBox={`0 0 ${fd.imageSize.width} ${fd.imageSize.height}`} className="pointer-events-none absolute inset-0 h-full w-full" preserveAspectRatio="none">
          {fd.detections.map((d, i) => (
            <rect key={i} data-class={d.class} x={d.bbox[0]} y={d.bbox[1]} width={d.bbox[2] - d.bbox[0]} height={d.bbox[3] - d.bbox[1]} fill="rgba(59,130,246,0.15)" stroke="#2563eb" strokeWidth={Math.max(2, fd.imageSize.width / 400)} />
          ))}
        </svg>
      )}
    </div>
  )
}

/** M9 manual review for ADMIN and REVIEWER (route guard + backend authorisation). Recording an outcome records the reviewer's assessment only: nothing is approved, rejected or paid. */
export function ManualReviewPage() {
  const { token, user, logout } = useAuth()
  const [tab, setTab] = useState<ReviewStatus | 'SUGGESTED'>('PENDING')
  const [mine, setMine] = useState(false)
  const [rows, setRows] = useState<ReviewCaseSummary[] | null>(null)
  const [suggested, setSuggested] = useState<ReviewSuggestion[] | null>(null)
  const [detail, setDetail] = useState<ReviewCaseDetail | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [note, setNote] = useState('')
  const [dField, setDField] = useState(FIELDS[0])
  const [dReason, setDReason] = useState(DISPUTE_REASONS[0])
  const [outcome, setOutcome] = useState<ReviewOutcome>('CONCERN_RECORDED')
  const [comment, setComment] = useState('')
  const [assignee, setAssignee] = useState('')
  const [filter, setFilter] = useState('')

  const fail = useCallback((e: unknown, fallback: string) => {
    if (e instanceof ApiError && e.status === 401) logout()
    setError(e instanceof Error ? e.message : fallback)
  }, [logout])

  const load = useCallback(async () => {
    if (!token) return
    try {
      setError(null)
      if (tab === 'SUGGESTED') setSuggested(await listReviewSuggestions(token))
      else setRows(await listReviewCases(token, tab, mine))
    } catch (e) { fail(e, 'Could not load the queue.') }
  }, [token, tab, mine, fail])

  useEffect(() => { void load() }, [load])

  const open = useCallback(async (caseId: string, keepError = false) => {
    if (!token) return
    try { setDetail(await getReviewCase(token, caseId)); if (!keepError) setError(null) } catch (e) { fail(e, 'Could not load the case.') }
  }, [token, fail])

  async function act(fn: () => Promise<unknown>, reopen?: string) {
    setBusy(true); setError(null)
    try { await fn(); await load(); if (reopen) await open(reopen) } catch (e) {
      if (e instanceof ApiError && e.status === 409 && reopen) { setError(e.message); await open(reopen, true) } else fail(e, 'The action failed.')
    } finally { setBusy(false) }
  }

  const needle = filter.trim().toLowerCase()
  const match = (x: { chequeFile?: string | null; chequeId: string; caseNumber?: number; assignedTo?: string | null }) =>
    !needle || [x.chequeFile ?? '', x.chequeId, String(x.caseNumber ?? ''), x.assignedTo ?? ''].some((v) => v.toLowerCase().includes(needle))

  const s = detail?.summary
  const mineCase = !!s && s.assignedTo === user?.username
  const canWork = !!s && s.status === 'IN_REVIEW' && mineCase && canWorkReviewCases(user?.role)
  const f = detail?.freshness

  return (
    <div className="space-y-6">
      <PageHeader icon={ClipboardCheck} title="Manual Review" subtitle="Review evidence and record your assessment. Recording an outcome does not approve, reject or pay anything and triggers no downstream action." />
      {error && <ErrorBanner message={error} />}
      <div className="grid grid-cols-1 items-start gap-5 xl:grid-cols-[minmax(320px,400px)_1fr]">
      <Card>
        <CardHeader title="Review queue" />
        <div role="tablist" className="mb-3 flex flex-wrap items-center gap-2">
          {TABS.map((t) => (
            <button key={t.id} role="tab" aria-selected={tab === t.id} onClick={() => { setTab(t.id); setDetail(null) }} className={`rounded-pill px-3.5 py-1.5 text-sm font-medium ${tab === t.id ? 'bg-secondary text-white' : 'bg-surface-subtle text-text-secondary hover:bg-border'}`}>{t.label}</button>
          ))}
          {tab === 'IN_REVIEW' && <label className="ml-2 flex items-center gap-1 text-sm"><input type="checkbox" checked={mine} onChange={(e) => setMine(e.target.checked)} /> Only mine</label>}
        </div>
        <div className="relative mb-3"><Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-text-secondary" aria-hidden="true" /><input aria-label="Search cases" value={filter} onChange={(e) => setFilter(e.target.value)} placeholder="Search by file, case number or reviewer" className="w-full rounded-sm border border-border bg-surface-subtle py-2 pl-9 pr-3 text-sm focus:border-secondary focus:outline-none focus:ring-2 focus:ring-secondary/20" /></div>
        {tab === 'SUGGESTED' ? (
          suggested === null ? <LoadingState label="Loading suggestions…" /> : suggested.filter(match).length === 0 ? <EmptyState title="Nothing suggested" description="No cheque without an open case has a reason to be looked at." /> : (
            <ul className="divide-y divide-border text-sm">
              {suggested.filter(match).map((x) => (
                <li key={x.chequeId} className="flex flex-wrap items-center justify-between gap-2 py-2">
                  <span>{x.chequeFile} <span className="text-xs text-text-secondary">· {x.reasons.join(', ')}</span></span>
                  {canWorkReviewCases(user?.role) && <Button variant="secondary" className="!px-3 !py-1" disabled={busy} onClick={() => void act(() => openReviewCase(token!, x.chequeId, 'VALIDATION_FLAG'))}>Open a review case</Button>}
                </li>
              ))}
            </ul>
          )
        ) : rows === null ? (error ? <EmptyState title="The queue could not be loaded" description="See the message above, then switch tabs or reload to try again." /> : <LoadingState label="Loading the queue…" />) : rows.filter(match).length === 0 ? <EmptyState title="No cases" description={filter ? 'No case matches this search.' : 'There are no cases in this state.'} /> : (
          <ul className="divide-y divide-border text-sm">
            {rows.filter(match).map((r) => (
              <li key={r.caseId} className="flex flex-wrap items-center justify-between gap-2 py-3">
                <button className="text-left font-medium text-secondary underline" onClick={() => void open(r.caseId)}>{r.chequeFile ?? r.chequeId} · case {r.caseNumber}</button>
                <span className="text-xs text-text-secondary">{r.status}{r.assignedTo ? ` · ${r.assignedTo}` : ''}{r.outcome ? ` · ${r.outcome}` : ''}</span>
                {r.status === 'PENDING' && canWorkReviewCases(user?.role) && <Button variant="secondary" className="!px-3 !py-1" disabled={busy} onClick={() => void act(() => claimReviewCase(token!, r.caseId))}>Claim</Button>}
              </li>
            ))}
          </ul>
        )}
      </Card>

      {detail && s && f && (
        <Card>
          <CardHeader title={`Case ${s.caseNumber}: ${detail.cheque?.file ?? s.chequeId}`} />
          {token && <AssessmentReportView key={s.chequeId} chequeId={s.chequeId} token={token} />}
          <p className="mb-3 text-sm text-text-secondary">Status {s.status}{s.assignedTo ? `, assigned to ${s.assignedTo}` : ' (unassigned)'} · opened by {s.openedBy} ({s.openedReason}){s.outcome ? ` · outcome ${s.outcome}` : ''}</p>

          <section aria-label="Evidence freshness" className={`mb-4 rounded-md px-4 py-3 text-sm ${f.noConcernAllowed ? 'bg-accent-light' : 'bg-warning-bg text-warning'}`}>
            <p className="font-semibold">{f.noConcernAllowed ? 'Evidence is fresh: a no-concern assessment can be recorded.' : 'A no-concern assessment cannot be recorded yet:'}</p>
            {f.blockers.length > 0 && <ul className="mt-1 list-disc pl-5">{f.blockers.map((b) => <li key={b}>{BLOCKER_TEXT[b] ?? b}</li>)}</ul>}
            {f.missingConfirmations.length > 0 && <p className="mt-1 text-xs">Missing confirmations: {f.missingConfirmations.join(', ')}</p>}
            {f.openDisputes.length > 0 && <p className="mt-1 text-xs">Disputed fields: {f.openDisputes.join(', ')}</p>}
          </section>

          <div className="mb-4 overflow-auto"><CaseImage chequeId={s.chequeId} token={token!} detail={detail} /></div>

          <section aria-label="Field detection" className="cd-section">
            <h3>Detected field regions</h3>
            {!detail.fieldDetection || detail.fieldDetection.status !== 'COMPLETED' ? <p className="text-text-secondary">Field detection: {detail.fieldDetection?.status ?? 'not available'}.</p> : (
              <ul className="mt-1 space-y-0.5">{detail.fieldDetection.states.map((x) => <li key={x.fieldClass} data-state={x.state}>{x.fieldClass}: {STATE_TEXT[x.state]}{x.conflict ? ' (conflict: detected after absence was confirmed)' : ''}{x.absenceNote ? ` · note by ${x.absenceConfirmedBy}` : ''}</li>)}</ul>
            )}
          </section>

          <section aria-label="Extracted values" className="cd-section">
            <h3>Values from each reading (kept separate; confidence values are not comparable between engines)</h3>
            <div className="overflow-x-auto"><table className="mt-1 w-full min-w-[560px] text-left [&_td]:py-1.5 [&_td]:pr-3 [&_th]:pr-3 [&_tr]:border-b [&_tr]:border-border"><thead className="text-xs text-text-secondary"><tr><th>Field</th><th>Standard (PP-OCRv5)</th><th>Dual: PP-OCRv5</th><th>Dual: PP-OCRv6 Small</th><th>Operator confirmed</th></tr></thead>
              <tbody>
                {(['payeeName', 'accountNumber', 'chequeDate', 'amountNumeric', 'amountWords', 'chequeNumber', 'ifsc', 'bankName'] as const).map((k) => {
                  const val = (e: { fields: Record<string, { value: string | null }> } | undefined | null) => e?.fields?.[k]?.value ?? '—'
                  const conf = detail.confirmations?.fields.find((c) => ({ payeeName: 'PAYEE_NAME', accountNumber: 'ACCOUNT_NUMBER', chequeDate: 'CHEQUE_DATE', amountNumeric: 'AMOUNT' } as Record<string, string>)[k] === c.field)
                  return <tr key={k}><td>{k}</td><td>{val(detail.ocr?.result)}</td><td>{val(detail.dualOcr?.baseline?.extraction)}</td><td>{val(detail.dualOcr?.candidate?.extraction)}</td><td>{conf?.current?.value ?? (conf ? 'not confirmed' : '—')}</td></tr>
                })}
              </tbody>
            </table></div>
            {detail.enhancement?.result && <p className="mt-1 text-xs text-text-secondary">Payee candidates (ranking is not a probability): {detail.enhancement.result.payee.decision}, {detail.enhancement.result.payee.candidates.length} candidate(s).</p>}
          </section>

          <section aria-label="Validation and risk" className="cd-section">
            <h3>Validation, fraud/anomaly evidence and risk recommendation</h3>
            <p>Validation: {detail.validation?.status ?? 'unavailable'}{detail.validation?.stale ? ' (STALE)' : ''}{detail.validation?.overall ? ` · overall ${detail.validation.overall}` : ''}</p>
            {detail.validation?.results?.map((r) => <p key={r.rule} className="text-xs text-text-secondary">{r.rule}: {r.outcome} ({r.severity})</p>)}
            <p>Fraud/anomaly: {detail.fraud?.status ?? 'unavailable'}{detail.fraud?.reviewPriority ? ` · review priority ${detail.fraud.reviewPriority}` : ''}</p>
            <p>Risk recommendation (recommendation only): {detail.decision?.status === 'COMPLETED' ? `${detail.decision.recommendation} · ${detail.decision.riskCategory}${detail.decision.stale ? ' (STALE)' : ''}` : (detail.decision?.status ?? 'not available')}</p>
            {Object.keys(detail.sectionErrors).length > 0 && <p className="text-xs text-warning">Some sections could not be loaded: {Object.keys(detail.sectionErrors).join(', ')}.</p>}
          </section>

          <section aria-label="History" className="cd-section">
            <h3>Review history</h3>
            <ol className="list-decimal space-y-1 pl-5 text-xs text-text-secondary">{detail.events.map((e, i) => <li key={i}>{e.type} · {e.actor} · {formatDateTime(e.at)}{e.detail && 'note' in e.detail ? ` · "${String(e.detail.note)}"` : ''}</li>)}</ol>
          </section>

          {canWork && (
            <section aria-label="Work this case" className="space-y-3 border-t border-border pt-3 text-sm">
              <div className="flex flex-wrap gap-2">
                <input aria-label="Note" value={note} onChange={(e) => setNote(e.target.value)} placeholder="Add a note (no personal data)" className="min-w-0 flex-1 rounded-sm border border-border px-3 py-1.5" />
                <Button variant="secondary" className="!px-3 !py-1.5" disabled={busy || !note.trim()} onClick={() => void act(async () => { await addReviewNote(token!, s.caseId, note.trim()); setNote('') }, s.caseId)}>Add note</Button>
                <Button variant="secondary" className="!px-3 !py-1.5" disabled={busy} onClick={() => void act(() => releaseReviewCase(token!, s.caseId), s.caseId)}>Release to queue</Button>
              </div>
              <div className="flex flex-wrap items-center gap-2">
                <select aria-label="Disputed field" value={dField} onChange={(e) => setDField(e.target.value)} className="rounded-sm border border-border px-2 py-1">{FIELDS.map((x) => <option key={x}>{x}</option>)}</select>
                <select aria-label="Dispute reason" value={dReason} onChange={(e) => setDReason(e.target.value)} className="rounded-sm border border-border px-2 py-1">{DISPUTE_REASONS.map((x) => <option key={x}>{x}</option>)}</select>
                <Button variant="secondary" className="!px-3 !py-1.5" disabled={busy} onClick={() => void act(() => disputeReviewField(token!, s.caseId, dField, dReason), s.caseId)}>Mark field as disputed</Button>
                {f.openDisputes.map((x) => <Button key={x} variant="secondary" className="!px-3 !py-1.5" disabled={busy} aria-label={`Resolve dispute on ${x}`} onClick={() => void act(() => resolveReviewDispute(token!, s.caseId, x, 'RESOLVED_BY_CONFIRMATION'), s.caseId)}>Resolve {x}</Button>)}
              </div>
              <div className="flex flex-wrap items-center gap-2">
                <select aria-label="Outcome" value={outcome} onChange={(e) => setOutcome(e.target.value as ReviewOutcome)} className="rounded-sm border border-border px-2 py-1">
                  {OUTCOMES.map((o) => <option key={o.id} value={o.id} disabled={o.id === 'REVIEWED_NO_CONCERN' && !f.noConcernAllowed}>{o.label}</option>)}
                </select>
                <input aria-label="Outcome comment" value={comment} onChange={(e) => setComment(e.target.value)} placeholder="Comment (optional, no personal data)" className="min-w-0 flex-1 rounded-sm border border-border px-3 py-1.5" />
                <Button className="!px-3 !py-1.5" disabled={busy} onClick={() => void act(() => completeReviewCase(token!, s.caseId, outcome, comment, s.version), s.caseId)}>Record my assessment</Button>
              </div>
              <p className="text-xs text-text-secondary">{detail.notice}</p>
            </section>
          )}
          {canAssignReviewCases(user?.role) && s.status !== 'COMPLETED' && (
            <div className="mt-2 flex items-center gap-2 text-sm">
              <input aria-label="Assign to reviewer" value={assignee} onChange={(e) => setAssignee(e.target.value)} placeholder="Reviewer username" className="rounded-sm border border-border px-2 py-1" />
              <Button variant="secondary" className="!px-3 !py-1.5" disabled={busy || !assignee.trim()} onClick={() => void act(() => assignReviewCase(token!, s.caseId, assignee.trim()), s.caseId)}>Assign</Button>
            </div>
          )}
          {s.status === 'PENDING' && canWorkReviewCases(user?.role) && <Button className="mt-2 !px-3 !py-1.5" disabled={busy} onClick={() => void act(() => claimReviewCase(token!, s.caseId), s.caseId)}>Claim this case</Button>}
        </Card>
      )}
      {!detail && <Card className="hidden xl:block"><EmptyState icon={ClipboardCheck} title="Select a case" description="Open a case from the queue to see its evidence, history and actions." /></Card>}
      </div>
    </div>
  )
}
