import { useCallback, useEffect, useState } from 'react'
import { Button } from './ui/Button'
import { getFraudAnalysis, runSignatureAnalysis, startFraudAnalysis, type FraudFinding, type FraudModuleView, type FraudRun, type SignatureAnalysis } from '../lib/api'

const human = (s: string) => s.replace(/_/g, ' ').toLowerCase()
const TONE: Record<string, string> = { COMPLETED: 'bg-success-bg text-success', INCONCLUSIVE: 'bg-warning-bg text-warning', NOT_ASSESSED: 'bg-surface-subtle text-text-secondary', ERROR: 'bg-danger-bg text-danger', IDLE: 'bg-surface-subtle text-text-secondary', NOT_AVAILABLE: 'bg-surface-subtle text-text-secondary', MATCH: 'bg-success-bg text-success', MISMATCH: 'bg-warning-bg text-warning' }
const Pill = ({ s }: { s: string }) => <span className={`rounded-pill px-2.5 py-0.5 text-xs font-semibold ${TONE[s] ?? 'bg-surface-subtle text-text-secondary'}`}>{s.replace(/_/g, ' ')}</span>

function ModuleCard({ title, status, children }: { title: string; status: string; children: React.ReactNode }) {
  return (
    <section aria-label={title} className="cd-panel flex min-w-0 flex-col gap-2">
      <div className="flex items-center justify-between gap-2"><h3 className="text-base font-semibold text-text-primary">{title}</h3><Pill s={status} /></div>
      {children}
    </section>
  )
}

function Findings({ list }: { list: FraudFinding[] }) {
  if (list.length === 0) return <p className="text-sm text-text-secondary">No findings recorded.</p>
  return <ul className="space-y-1 text-sm">{list.map((f, i) => <li key={i}><span className="font-medium">{human(f.code)}</span>{f.strength ? <span className="text-text-secondary"> · {f.strength.toLowerCase()} indicator</span> : <span className="text-text-secondary"> · {f.tier.toLowerCase()}</span>}
    {f.regions.length > 0 && <span className="block text-xs text-text-secondary">affected region (page {f.regions[0].page}): {f.regions[0].bbox.join(', ')}</span>}
    {f.references.length > 0 && <span className="block text-xs text-text-secondary">matches cheque {f.references.map((r) => r.id.slice(0, 8)).join(', ')} on {f.references.map((r) => human(r.matchedOn)).join(', ')}</span>}</li>)}</ul>
}

/** Four modules only: Tampering, Duplicate Cheque, Signature Mismatch, Unusual Patterns (kept idle). Account status, payee and funds checks are NOT part of this view. */
export function FraudWorkspace({ chequeId, token, canRun, caseId }: { chequeId: string; token: string; canRun: boolean; caseId?: string | null }) {
  const [run, setRun] = useState<FraudRun | null>(null)
  const [sig, setSig] = useState<SignatureAnalysis | null>(null)
  const [sigError, setSigError] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const load = useCallback(async () => {
    try { setRun(await getFraudAnalysis(token, chequeId)); setError(null) } catch (e) { setError(e instanceof Error ? e.message : 'Could not load the fraud analysis.') }
  }, [token, chequeId])
  useEffect(() => { void load() }, [load])
  useEffect(() => { if (run?.status !== 'RUNNING') return; const t = setTimeout(() => void load(), 2000); return () => clearTimeout(t) }, [run, load])

  async function runAll() {
    setBusy(true); setError(null); setSigError(null)
    try { setRun(await startFraudAnalysis(token, chequeId)) } catch (e) { setError(e instanceof Error ? e.message : 'Could not start the fraud analysis.') }
    try { setSig(await runSignatureAnalysis(token, chequeId)) } catch (e) { setSig(null); setSigError(e instanceof Error ? e.message : 'The signature check is unavailable.') }
    setBusy(false)
  }

  const mod = (m: FraudModuleView['module']) => run?.modules.find((x) => x.module === m)
  const findings = (m: FraudModuleView['module']) => (run?.findings ?? []).filter((f) => f.module === m)
  const T = mod('TAMPERING'), D = mod('DUPLICATE')
  const notRun = !run || run.status === 'NOT_RUN'
  const st = (m?: FraudModuleView) => (notRun ? 'NOT_ASSESSED' : m?.status ?? 'NOT_ASSESSED')
  const cmp = sig?.comparison.status ?? 'NOT_AVAILABLE'

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2 text-sm">
        <span className="text-text-secondary">Cheque {chequeId.slice(0, 8)}{caseId ? ` · case ${caseId.slice(0, 8)}` : ''}{run?.status === 'RUNNING' ? ' · running…' : run?.completedAt ? ' · analysed' : ''}</span>
        {canRun && <Button onClick={() => void runAll()} loading={busy || run?.status === 'RUNNING'}>{notRun ? 'Run fraud checks' : 'Re-run fraud checks'}</Button>}
      </div>
      {error && <p role="alert" className="text-sm text-danger">{error}</p>}
      {notRun && !error && <p className="text-sm text-text-secondary">No fraud analysis has been run for this cheque.</p>}
      <div className="grid grid-cols-1 items-stretch gap-4 lg:grid-cols-2">
        <ModuleCard title="Tampering Detection" status={st(T)}>
          <p className="text-xs text-text-secondary">A labelled image-forensics baseline (file-structure facts and one experimental pixel-noise indicator). It is NOT a trained AI model; indicators are capped at weak and never prove tampering.</p>
          {T?.reasonCode && <p className="text-sm text-warning">{human(T.reasonCode)}</p>}
          {!notRun && <Findings list={findings('TAMPERING')} />}
        </ModuleCard>
        <ModuleCard title="Duplicate Cheque Detection" status={st(D)}>
          <p className="text-xs text-text-secondary">Shows the existing duplicate results (same file hash, same cheque reference). A duplicate is a fact about the data, not proof of fraud.</p>
          {!notRun && <Findings list={findings('DUPLICATE').filter((f) => f.code.startsWith('M5_') || f.tier !== 'INCONCLUSIVE')} />}
          {!notRun && findings('DUPLICATE').every((f) => f.code.startsWith('NEAR_')) && <p className="text-sm text-text-secondary">No earlier cheque with the same file or cheque reference was found.</p>}
        </ModuleCard>
        <ModuleCard title="Signature Mismatch Detection" status={cmp === 'NOT_AVAILABLE' && !sig ? 'NOT_AVAILABLE' : cmp}>
          {!sig && !sigError && <p className="text-sm text-text-secondary">Run the fraud checks to extract the signature and look up its reference by cheque number.</p>}
          {sigError && <p className="text-sm text-warning">{sigError}</p>}
          {sig && (
            <>
              <p className="text-sm">Cheque number <span className="font-medium">{sig.ocrChequeNumber ?? 'not read'}</span> · reference cheque number <span className="font-medium">{sig.reference.chequeNumber ?? 'none'}</span> ({human(sig.reference.status)})</p>
              <div className="flex gap-3">
                <figure><div className="flex h-24 items-center justify-center rounded border border-border bg-white p-1">{sig.extraction.image ? <img src={sig.extraction.image} alt="Signature from the cheque" className="max-h-full" /> : <span className="text-xs text-text-secondary">no signature extracted</span>}</div><figcaption className="text-xs text-text-secondary">Cheque signature</figcaption></figure>
                <figure><div className="flex h-24 items-center justify-center rounded border border-border bg-white p-1">{sig.reference.image ? <img src={sig.reference.image} alt="Reference signature" className="max-h-full" /> : <span className="text-xs text-text-secondary">no reference</span>}</div><figcaption className="text-xs text-text-secondary">Reference signature</figcaption></figure>
              </div>
              <p className="text-sm">{sig.comparison.similarityPercent != null ? `Signature similarity score ${Math.round(sig.comparison.similarityPercent)}% (model similarity score, not a probability).` : 'No similarity score: the comparison model has no trained weights, so nothing was scored.'}</p>
              {sig.warnings.length > 0 && <p className="text-xs text-warning">{sig.warnings.map(human).join(' · ')}</p>}
              <p className="text-xs text-text-secondary">A same-cheque reference comparison does not independently verify the account holder's identity. A missing reference is not a mismatch.</p>
            </>
          )}
        </ModuleCard>
        <ModuleCard title="Unusual Patterns" status="IDLE">
          <p className="text-sm text-text-secondary">Coming soon. This module is intentionally idle: no anomaly detection is run and no pattern score or alert exists.</p>
        </ModuleCard>
      </div>
      <p className="text-xs text-text-secondary">Findings are facts and uncalibrated indicators for a person to review. They are not proof of fraud and not a decision.</p>
    </div>
  )
}
