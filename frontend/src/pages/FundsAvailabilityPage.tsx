import { useEffect, useState } from 'react'
import { Wallet } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { Button } from '../components/ui/Button'
import { Card, CardHeader } from '../components/ui/Card'
import { EmptyState } from '../components/ui/EmptyState'
import { ErrorBanner, PageHeader } from '../components/ui/PageHeader'
import { LoadingState } from '../components/ui/LoadingState'
import { formatDateTime } from '../lib/datetime'
import { ApiError, getFundsAvailability, listCheques, type ChequePage, type ChequeRecord, type FundsAvailability } from '../lib/api'

const inr = (n: number | null) => (n == null ? '—' : `₹${n.toLocaleString('en-IN', { maximumFractionDigits: 2 })}`)
const TONE: Record<FundsAvailability['status'], { label: string; cls: string }> = {
  SUFFICIENT_FUNDS: { label: 'SUFFICIENT FUNDS', cls: 'bg-success-bg text-success' },
  INSUFFICIENT_FUNDS: { label: 'INSUFFICIENT FUNDS', cls: 'bg-danger-bg text-danger' },
  NOT_AVAILABLE: { label: 'NOT AVAILABLE', cls: 'bg-surface-subtle text-text-secondary' },
  INCONCLUSIVE: { label: 'INCONCLUSIVE', cls: 'bg-warning-bg text-warning' },
}

/** Cheque amount against the MOCK reference balance of the same cheque number. A financial check only: not fraud detection, and never a decision. */
export function FundsAvailabilityPage() {
  const { token, logout } = useAuth()
  const [records, setRecords] = useState<ChequePage | null>(null)
  const [selected, setSelected] = useState<ChequeRecord | null>(null)
  const [result, setResult] = useState<FundsAvailability | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const fail = (e: unknown, f: string) => { if (e instanceof ApiError && e.status === 401) logout(); setError(e instanceof Error ? e.message : f) }
  useEffect(() => { if (token) listCheques(token, 0, 20).then(setRecords).catch((e) => fail(e, 'Could not load cheques.')) }, [token]) // eslint-disable-line react-hooks/exhaustive-deps
  async function open(c: ChequeRecord) {
    if (!token) return
    setSelected(c); setResult(null); setError(null); setBusy(true)
    try { setResult(await getFundsAvailability(token, c.chequeId)) } catch (e) { fail(e, 'Could not check funds availability.') } finally { setBusy(false) }
  }
  const ready = records?.content.filter((c) => c.status === 'OCR_COMPLETED') ?? []
  const tone = result ? TONE[result.status] : null
  return (
    <div className="space-y-6">
      <PageHeader icon={Wallet} title="Funds Availability" subtitle="Cheque amount against the reference balance of the same cheque number. This is a financial check, separate from Validation and Fraud Detection." />
      <Card>
        <CardHeader title="Cheques ready to check" />
        {!records ? <LoadingState label="Loading cheques…" /> : ready.length === 0 ? <EmptyState title="No cheques ready" description="Cheques appear here once their text has been read." /> : (
          <ul className="divide-y divide-border">{ready.map((c) => (
            <li key={c.chequeId} className={`flex flex-wrap items-center justify-between gap-2 px-2 py-3 text-sm ${selected?.chequeId === c.chequeId ? 'bg-accent-light' : ''}`}>
              <span className="font-medium">{c.originalFilename} <span className="text-text-secondary">· {formatDateTime(c.uploadedAt)}</span></span>
              <Button variant="secondary" onClick={() => void open(c)} disabled={busy}>Check funds</Button>
            </li>))}</ul>)}
      </Card>
      {error && <ErrorBanner message={error} />}
      {busy && <LoadingState label="Checking funds availability…" />}
      {result && tone && (
        <Card>
          <CardHeader title={`Funds availability: ${selected?.originalFilename ?? ''}`} />
          <div className="mb-3 flex flex-wrap items-center gap-3"><span className={`rounded-pill px-3 py-1 text-sm font-semibold ${tone.cls}`}>{tone.label}</span>
            {result.status === 'INSUFFICIENT_FUNDS' && <span className="text-sm text-text-secondary">A financial condition, not evidence of fraud.</span>}</div>
          <dl className="grid gap-x-8 gap-y-1 text-sm sm:grid-cols-2">
            {([
              ['Cheque number (OCR)', result.chequeNumber ?? 'Not available'],
              ['Reference cheque number', result.referenceChequeNumber ?? 'Not available'],
              ['Cheque amount', `${inr(result.chequeAmount)} (${result.amountBasis})`],
              ['Available balance (mock)', inr(result.availableBalance)],
              ['Difference (balance − amount)', inr(result.difference)],
              ['Shortfall', result.shortfall != null ? inr(result.shortfall) : 'None'],
              ['Reference data source', result.referenceSource ?? 'Not available'],
              ['Balance imported', result.balanceImportedAt ? formatDateTime(result.balanceImportedAt) : 'Not available'],
            ] as [string, string][]).map(([k, v]) => <div key={k} className="flex justify-between gap-3 border-b border-border py-1"><dt className="text-text-secondary">{k}</dt><dd className="font-medium">{v}</dd></div>)}
          </dl>
          {result.amountLowConfidence && <p className="mt-3 text-sm text-warning">The amount is a low-confidence OCR reading. Please confirm it before relying on this result.</p>}
          {result.reasons.length > 0 && <ul className="mt-3 list-disc pl-5 text-sm text-warning">{result.reasons.map((r) => <li key={r}>{r}</li>)}</ul>}
          <p className="mt-3 text-xs text-text-secondary">{result.notice}</p>
        </Card>)}
    </div>
  )
}
