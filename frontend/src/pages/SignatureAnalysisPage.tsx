import { useCallback, useEffect, useState } from 'react'
import { PenLine } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { Button } from '../components/ui/Button'
import { Card, CardHeader } from '../components/ui/Card'
import { EmptyState } from '../components/ui/EmptyState'
import { ErrorBanner, PageHeader } from '../components/ui/PageHeader'
import { LoadingState } from '../components/ui/LoadingState'
import { formatDateTime } from '../lib/datetime'
import { ApiError, fetchChequeImage, listCheques, runSignatureAnalysis, type ChequePage, type ChequeRecord, type SignatureAnalysis } from '../lib/api'

const STATUS_TEXT: Record<string, string> = { MATCH: 'MATCH', MISMATCH: 'MISMATCH', INCONCLUSIVE: 'INCONCLUSIVE', NOT_AVAILABLE: 'NOT AVAILABLE' }
const STATUS_TONE: Record<string, string> = {
  MATCH: 'bg-success-bg text-success', MISMATCH: 'bg-warning-bg text-warning', INCONCLUSIVE: 'bg-surface-subtle text-text-secondary', NOT_AVAILABLE: 'bg-surface-subtle text-text-secondary',
}
const WARN: Record<string, string> = {
  NO_CHEQUE_NUMBER: 'No cheque number is available for this cheque, so no reference signature can be looked up.',
  NO_REFERENCE_FOR_CHEQUE: 'No reference signature exists for this cheque number.',
  AMBIGUOUS_REFERENCE: 'More than one reference record has this cheque number, so no reference was chosen.',
  SIGNATURE_NOT_EXTRACTED: 'No signature could be extracted from the cheque image.',
  POOR_QUALITY_SIGNATURE: 'The extracted signature is too small, faint or blurred for a reliable comparison.',
  CROP_OVERLAPS_PRINTED_TEXT: 'The crop may include printed text or the barcode.',
  MODEL_UNAVAILABLE: 'The comparison model is not available.',
  REFERENCE_UNREADABLE: 'The reference image could not be read.',
}

function Gauge({ percent }: { percent: number | null }) {
  return (
    <div role="progressbar" aria-label="Signature Similarity Score" aria-valuemin={0} aria-valuemax={100} aria-valuenow={percent ?? undefined} className="h-3 w-full overflow-hidden rounded-full bg-surface-subtle">
      <div className="h-full bg-secondary" style={{ width: `${percent ?? 0}%` }} />
    </div>
  )
}

function Panel({ title, image, alt, rows }: { title: string; image: string | null; alt: string; rows: [string, string][] }) {
  return (
    <Card>
      <CardHeader title={title} />
      <div className="flex h-40 items-center justify-center rounded-md border border-border bg-white p-2">
        {image ? <img src={image} alt={alt} className="max-h-full max-w-full object-contain" /> : <span className="text-sm text-text-secondary">No image</span>}
      </div>
      <dl className="mt-3 space-y-1 text-sm">
        {rows.map(([k, v]) => <div key={k} className="flex justify-between gap-3"><dt className="text-text-secondary">{k}</dt><dd className="font-medium text-text-primary">{v}</dd></div>)}
      </dl>
    </Card>
  )
}

/** Extraction, reference lookup by account number and Siamese comparison. A review aid: never an approval, a rejection or proof of fraud. */
export function SignatureAnalysisPage() {
  const { token, logout } = useAuth()
  const [records, setRecords] = useState<ChequePage | null>(null)
  const [selected, setSelected] = useState<ChequeRecord | null>(null)
  const [result, setResult] = useState<SignatureAnalysis | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [chequeUrl, setChequeUrl] = useState<string | null>(null)

  useEffect(() => () => { if (chequeUrl) URL.revokeObjectURL(chequeUrl) }, [chequeUrl])

  const fail = useCallback((e: unknown, fallback: string) => {
    if (e instanceof ApiError && e.status === 401) logout()
    setError(e instanceof Error ? e.message : fallback)
  }, [logout])

  useEffect(() => {
    if (token) listCheques(token, 0, 20).then(setRecords).catch((e) => fail(e, 'Could not load cheques.'))
  }, [token, fail])

  async function run(c: ChequeRecord) {
    if (!token) return
    setSelected(c); setResult(null); setError(null); setBusy(true); setChequeUrl(null)
    try { setResult(await runSignatureAnalysis(token, c.chequeId)) } catch (e) { fail(e, 'Signature analysis could not be completed.') } finally { setBusy(false) }
  }

  const ready = records?.content.filter((c) => c.status === 'OCR_COMPLETED') ?? []
  const cmp = result?.comparison
  const pct = cmp?.similarityPercent ?? null

  return (
    <div className="space-y-6">
      <PageHeader icon={PenLine} title="Signature Analysis" subtitle="AI-powered signature extraction and verification." />
      <Card>
        <CardHeader title="Cheques ready for analysis" />
        {!records ? <LoadingState label="Loading cheques…" /> : ready.length === 0 ? <EmptyState title="No cheques ready" description="Cheques appear here once their text has been read." /> : (
          <ul className="divide-y divide-border">
            {ready.map((c) => (
              <li key={c.chequeId} className={`flex flex-wrap items-center justify-between gap-2 px-2 py-3 text-sm ${selected?.chequeId === c.chequeId ? 'bg-accent-light' : ''}`}>
                <span className="font-medium">{c.originalFilename ?? c.chequeId}</span>
                <Button onClick={() => void run(c)} disabled={busy}>{selected?.chequeId === c.chequeId && result ? 'Re-run analysis' : 'Analyse signature'}</Button>
              </li>
            ))}
          </ul>
        )}
      </Card>

      {error && <ErrorBanner message={error} />}
      {busy && <LoadingState label="Extracting and comparing the signature…" />}

      {result && cmp && selected && (
        <>
          <Card>
            <div className="mb-2 text-sm text-text-secondary">Cheque number</div>
            <div className="mb-3 text-3xl font-bold tracking-wide text-text-primary" aria-label="Extracted cheque number">{result.ocrChequeNumber ?? 'Not available'}</div>
            <div className="flex flex-wrap items-center justify-between gap-2 text-sm">
              <span><span className="text-text-secondary">Cheque </span><span className="font-medium">{selected.originalFilename ?? selected.chequeId}</span></span>
              <span className="text-text-secondary">Analysis status: <span className="font-medium text-text-primary">Completed</span></span>
            </div>
          </Card>

          <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
            <Panel title="Extracted Cheque Signature" image={result.extraction.image} alt="Signature extracted from the cheque" rows={[
              ['Cheque number (OCR)', result.ocrChequeNumber ?? 'Not available'],
              ['Account number (OCR)', result.ocrAccountNumber ?? 'Not available'],
              ['Extraction status', result.extraction.status === 'EXTRACTED' ? (result.extraction.usable ? 'Extracted' : 'Extracted, low quality') : 'Not found'],
            ]} />
            <Panel title="Reference Signature" image={result.reference.image} alt="Reference signature" rows={[
              ['Reference cheque number', result.reference.chequeNumber ?? 'Not available'],
              ['Reference account number', result.reference.accountNumber ?? 'Not available'],
              ['Retrieval status', result.reference.status === 'FOUND' ? 'Found' : result.reference.status === 'NOT_FOUND' ? 'REFERENCE NOT FOUND' : result.reference.status === 'AMBIGUOUS' ? 'AMBIGUOUS (not used)' : 'NOT AVAILABLE'],
            ]} />
          </div>

          <Card>
            <CardHeader title="Signature Similarity Score" />
            <div className="flex flex-wrap items-center gap-4">
              <div className="text-5xl font-bold text-text-primary" aria-label="Signature Similarity Score">{pct === null ? '—' : `${Math.round(pct)}%`}</div>
              <span className={`rounded-full px-3 py-1 text-sm font-semibold ${STATUS_TONE[cmp.status]}`}>{STATUS_TEXT[cmp.status]}</span>
              <span className="text-sm text-text-secondary">Model: {result.model.name}</span>
            </div>
            <div className="mt-3"><Gauge percent={pct} /></div>
            <p className="mt-3 text-sm text-text-secondary">
              The reference is the signature of the same cheque, so this is a record-level comparison and does not verify the account holder's identity. The Signature Similarity Score is a model similarity score, not a probability that the signature is authentic. A mismatch is a flag for human review, not proof of fraud, and a match does not prove authenticity.
            </p>
          </Card>

          <Card>
            <CardHeader title="Analysis details" />
            <dl className="grid gap-x-8 gap-y-1 text-sm sm:grid-cols-2">
              {([
                ['OCR cheque number', `${result.ocrChequeNumber ?? 'Not available'} (${result.chequeNumberBasis})`],
                ['OCR account number (not a lookup key)', `${result.ocrAccountNumber ?? 'Not available'} (${result.accountBasis})`],
                ['Reference lookup', result.reference.status],
                ['Signature extraction', result.extraction.status],
                ['Similarity score', pct === null ? 'Not computed' : `${pct.toFixed(1)}% (cosine ${cmp.similarity})`],
                ['Model version', result.model.version ?? 'Unavailable'],
                ['Analysis time', formatDateTime(result.analyzedAt)],
              ] as [string, string][]).map(([k, v]) => <div key={k} className="flex justify-between gap-3 border-b border-border py-1"><dt className="text-text-secondary">{k}</dt><dd className="font-medium">{v}</dd></div>)}
            </dl>
            {(result.warnings.length > 0 || result.extraction.warnings.length > 0) && (
              <ul className="mt-3 list-disc space-y-1 pl-5 text-sm text-warning">
                {result.warnings.map((w) => <li key={w}>{WARN[w] ?? w}</li>)}
              </ul>
            )}
            <ul className="mt-3 list-disc space-y-1 pl-5 text-xs text-text-secondary">{result.limitations.map((l) => <li key={l}>{l}</li>)}</ul>
            <div className="mt-3"><Button variant="secondary" onClick={() => { if (chequeUrl) setChequeUrl(null); else if (token) void fetchChequeImage(token, selected.chequeId).then((b) => setChequeUrl(URL.createObjectURL(b))).catch((e) => fail(e, 'Could not load the cheque image.')) }}>{chequeUrl ? 'Hide original cheque' : 'View original cheque'}</Button></div>
            {chequeUrl && <img src={chequeUrl} alt="Original cheque" className="mt-3 max-w-full rounded-md border border-border" />}
          </Card>
        </>
      )}
    </div>
  )
}
