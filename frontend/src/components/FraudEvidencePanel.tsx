import { useCallback, useEffect, useRef, useState } from 'react'
import { AlertCircle, Loader2 } from 'lucide-react'
import { Button } from './ui/Button'
import { AnomalyAnalysis } from './AnomalyAnalysis'
import {
  fetchChequeImage,
  getFraudAnalysis,
  startFraudAnalysis,
  type FindingTier,
  type FraudFinding,
  type FraudModuleName,
  type FraudModuleView,
  type FraudRun,
  type ReviewPriority,
} from '../lib/api'

const MODULES: Record<FraudModuleName, string> = {
  TAMPERING: 'Image integrity',
  DUPLICATE: 'Duplicate evidence',
  SIGNATURE: 'Signature region',
  PATTERNS: 'Unusual patterns',
  ANOMALY: 'Amount and transaction anomalies',
}

const MODULE_STATUS: Record<FraudModuleView['status'], string> = {
  COMPLETED: 'Assessed',
  INCONCLUSIVE: 'Inconclusive',
  NOT_ASSESSED: 'Not assessed',
  ERROR: 'Could not be evaluated',
}

const BAND: Record<ReviewPriority, string> = {
  NONE_RAISED: 'No indicators raised',
  ELEVATED: 'Elevated review priority',
  HIGH: 'High review priority',
}

const TIERS: { tier: FindingTier; title: string; note: string }[] = [
  { tier: 'VERIFIED_FINDING', title: 'Verified facts', note: 'Facts about the data. A fact is not a conclusion that fraud occurred.' },
  { tier: 'SUSPICIOUS_INDICATOR', title: 'Suspicious indicators', note: 'Heuristic signals. Strength is ordinal and uncalibrated; never proof.' },
  { tier: 'INCONCLUSIVE', title: 'Inconclusive', note: 'Could not be assessed. This says nothing either way.' },
]

const CODES: Record<string, string> = {
  M5_DUPLICATE_FILE_SHA256: 'The same file was uploaded for another cheque (reported by validation).',
  M5_DUPLICATE_CHEQUE_REFERENCE: 'Another cheque in this system has the same bank, account and cheque number (reported by validation).',
  SOFTWARE_TAG_PRESENT: 'The file carries a software tag.',
  EDITOR_SOFTWARE_TAG: 'The file’s software tag names an image-editing program.',
  PDF_MULTIPLE_REVISIONS: 'The PDF has more than one saved revision.',
  NOISE_LEVEL_INCONSISTENCY: 'A region has a different noise level from the rest of the page (experimental).',
  ACCOUNT_BURST: 'Many other cheques of the same confirmed account were validated in a short window.',
  PAYEE_REUSE_ACROSS_ACCOUNTS: 'The same confirmed payee appears on cheques of several other accounts.',
  DATE_CLUSTER: 'Many cheques of the same confirmed account carry the same confirmed date.',
  NEAR_DUPLICATE_NOT_ASSESSED: 'Near-duplicate detection is not available in this release.',
  SIGNATURE_COMPARISON_NOT_PERFORMED: 'Signatures are not compared in this release. Only the region and image quality are assessed.',
  SIGNATURE_REGION_NOT_LOCATED: 'No signature-like region was found.',
  IMAGE_NOT_SUITABLE_FOR_PIXEL_CHECKS: 'The image is not suitable for pixel-level checks.',
  M5_VALIDATION_NOT_RUN: 'Validation has not been run for this cheque.',
  ACCOUNT_NOT_CONFIRMED_IN_M5: 'The account has not been confirmed in validation.',
  MODULE_DISABLED: 'This module is switched off.',
  MODULE_NOT_IMPLEMENTED: 'This module has no detectors yet, so nothing was assessed.',
  SIGNATURE_COMPARISON_NOT_PERFORMED_REASON: 'Signatures are not compared in this release.',
  AI_SERVICE_UNAVAILABLE: 'The analysis service is not available.',
  AI_SERVICE_TIMEOUT: 'The analysis service took too long.',
  AI_SERVICE_ERROR: 'The analysis service reported an error.',
  AI_RESPONSE_INVALID: 'The analysis service returned a result that could not be accepted.',
  MODULE_ERROR: 'This module failed.',
  AMOUNT_HIGH_FOR_ACCOUNT: 'The confirmed amount is unusually high compared with this account’s earlier confirmed amounts.',
  AMOUNT_LOW_FOR_ACCOUNT: 'The confirmed amount is unusually low compared with this account’s earlier confirmed amounts.',
  AMOUNT_STEP_CHANGE: 'The confirmed amount is much larger or smaller than this account’s most recent confirmed amounts.',
  CHEQUE_FREQUENCY_BURST: 'More cheques than usual for this account fall within one short window of confirmed dates.',
  NEW_PAYEE_FOR_ACCOUNT: 'The confirmed payee has not appeared on this account before. This is common and legitimate (weak signal).',
  INSUFFICIENT_AMOUNT_HISTORY: 'Not enough earlier confirmed amounts for this account to compare with.',
  INSUFFICIENT_RECENT_AMOUNTS: 'Not enough recent confirmed amounts for this account to compare with.',
  INSUFFICIENT_DATE_HISTORY: 'Not enough earlier confirmed cheque dates for this account to compare with.',
  INSUFFICIENT_PAYEE_HISTORY: 'Not enough earlier confirmed payees for this account to compare with.',
  AMOUNT_NOT_CONFIRMED: 'The amount has not been confirmed by an operator, so amount checks were not run.',
  CHEQUE_DATE_NOT_CONFIRMED: 'The cheque date has not been confirmed by an operator, so the frequency check was not run.',
  PAYEE_NOT_CONFIRMED: 'The payee has not been confirmed by an operator, so the payee check was not run.',
  ACCOUNT_NOT_RESOLVED: 'The account was not resolved in validation, so no comparison with its history was possible.',
  NOTHING_ASSESSABLE: 'None of the anomaly checks could be run.',
}

const LIMITS: Record<string, string> = {
  UNCALIBRATED_THRESHOLDS: 'Thresholds are uncalibrated.',
  UNCALIBRATED_HEURISTICS: 'Heuristics are uncalibrated.',
  NO_EVALUATION_DATA: 'No evaluation data exists for this check.',
  PRINTED_PATTERNS_CAN_TRIGGER_FALSE_INDICATORS: 'Printed patterns can trigger false indicators.',
  FORMAT_CONVERSION_CAN_ERASE_TRACES: 'Format conversion can erase traces.',
  CLEAN_RESULT_IS_NOT_EVIDENCE_OF_AUTHENTICITY: 'A clean result is not evidence of authenticity.',
  LOCATION_IS_A_LAYOUT_GUESS: 'The region is a layout guess.',
  NO_SIGNATURE_COMPARISON_IN_THIS_RELEASE: 'No signature comparison in this release.',
  THRESHOLDS_ARE_UNVALIDATED_ASSUMPTIONS: 'Thresholds are unvalidated assumptions.',
  UNUSUAL_IS_NOT_FRAUDULENT: 'Unusual does not mean fraudulent.',
  AMOUNT_PATTERNS_ARE_OUT_OF_SCOPE: 'Amount patterns are out of scope.',
  NEAR_DUPLICATE_NOT_ASSESSED: 'Near-duplicate detection is not available.',
  DUPLICATE_IS_A_FACT_NOT_PROOF_OF_FRAUD: 'A duplicate is a fact, not proof of fraud.',
  BASELINE_IS_THIS_SYSTEMS_OWN_CONFIRMED_RECORDS_ONLY: 'The comparison uses only this system’s own operator-confirmed records.',
  NO_BANK_TRANSACTION_HISTORY: 'No bank transaction history is available.',
  EXACT_DUPLICATES_AND_M5_CRITICAL_FAILURES_EXCLUDED: 'Exact duplicate files and cheques with a critical validation failure are left out of the comparison.',
  HISTORY_ORDER_IS_CONFIRMATION_TIME_NOT_CHEQUE_DATE: 'Recent means most recently confirmed, not most recent cheque date.',
  DETECTORS_NOT_EVALUATED_AGAINST_LABELLED_DATA: 'These checks have not been evaluated against labelled data.',
}

const text = (code: string, map: Record<string, string>) => map[code] ?? code.replace(/_/g, ' ').toLowerCase()

interface Props {
  chequeId: string
  token: string
  canRun: boolean
}

export function FraudEvidencePanel({ chequeId, token, canRun }: Props) {
  const [run, setRun] = useState<FraudRun | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [starting, setStarting] = useState(false)
  const [overlay, setOverlay] = useState<FraudFinding | null>(null)
  const [imageUrl, setImageUrl] = useState<string | null>(null)
  const [imageNote, setImageNote] = useState<string | null>(null)
  const [natural, setNatural] = useState<{ w: number; h: number } | null>(null)
  const urlRef = useRef<string | null>(null)

  const load = useCallback(async () => {
    try {
      setRun(await getFraudAnalysis(token, chequeId))
      setError(null)
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not load the analysis.')
    }
  }, [token, chequeId])

  useEffect(() => {
    void load()
  }, [load])

  useEffect(() => {
    if (run?.status !== 'RUNNING') return
    const t = setTimeout(() => void load(), 2000)
    return () => clearTimeout(t)
  }, [run, load])

  useEffect(() => () => { if (urlRef.current) URL.revokeObjectURL(urlRef.current) }, [])

  async function start() {
    setStarting(true)
    setError(null)
    try {
      setRun(await startFraudAnalysis(token, chequeId))
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not start the analysis.')
    } finally {
      setStarting(false)
    }
  }

  async function showOverlay(f: FraudFinding) {
    setOverlay(f)
    if (imageUrl || imageNote) return
    try {
      const blob = await fetchChequeImage(token, chequeId)
      if (blob.type === 'application/pdf') {
        setImageNote('Region overlays are not available for PDF files.')
        return
      }
      urlRef.current = URL.createObjectURL(blob)
      setImageUrl(urlRef.current)
    } catch (e) {
      setImageNote(e instanceof Error ? e.message : 'Could not load the cheque image.')
    }
  }

  const completed = run?.status === 'COMPLETED'
  const tierFindings = (tier: FindingTier) => run?.findings.filter((f) => f.tier === tier) ?? []

  return (
    <section aria-label="Fraud analysis" className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="text-sm text-text-secondary">{run?.notice ?? 'Indicators are not proof of fraud and are not a decision.'}</p>
        {canRun && (
          <Button onClick={start} loading={starting || run?.status === 'RUNNING'}>
            {completed ? 'Re-run analysis' : 'Run analysis'}
          </Button>
        )}
      </div>

      {error && (
        <div role="alert" className="flex items-start gap-2 rounded-md bg-danger-bg px-4 py-3 text-sm text-danger">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{error}</span>
        </div>
      )}
      {run?.status === 'RUNNING' && (
        <p className="flex items-center gap-2 text-sm text-text-secondary" aria-live="polite">
          <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" /> Analysing…
        </p>
      )}
      {run?.status === 'NOT_RUN' && <p className="text-sm text-text-secondary">No analysis has been run for this cheque.</p>}
      {run?.status === 'FAILED' && <p className="text-sm text-danger">The last analysis did not finish ({run.errorCode}). You can run it again.</p>}
      {run?.stale && <p className="rounded-md bg-surface-subtle px-4 py-3 text-sm text-text-secondary">Inputs changed since this analysis. Run it again to update it.</p>}

      {completed && run.reviewPriority && (
        <div className="rounded-md border border-border px-4 py-3">
          <p className="text-sm text-text-secondary">Investigation priority</p>
          <p className="text-lg font-semibold text-text-primary">{BAND[run.reviewPriority]}</p>
          <p className="text-xs text-text-secondary">This is a label to help decide what to look at first. It is not a probability of fraud, not a score and not a decision.</p>
          {run.priorityContributions && run.priorityContributions.length > 0 && (
            <ul className="mt-2 list-disc pl-5 text-xs text-text-secondary">
              {run.priorityContributions.map((c, i) => (
                <li key={i}>{`${MODULES[c.module as FraudModuleName] ?? c.module}: ${text(c.code, CODES)} (${c.strength.toLowerCase()}, ${c.points} point${c.points === 1 ? '' : 's'})`}</li>
              ))}
            </ul>
          )}
        </div>
      )}

      {completed && (
        <>
          <div className="overflow-x-auto rounded-md border border-border">
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-border-strong bg-surface-subtle text-left">
                  <th className="px-4 py-2 font-medium">Check</th>
                  <th className="px-4 py-2 font-medium">Status</th>
                  <th className="px-4 py-2 font-medium">Notes</th>
                </tr>
              </thead>
              <tbody>
                {run.modules.map((m) => (
                  <tr key={m.module} className="border-b border-border align-top last:border-0">
                    <td className="px-4 py-2 font-medium">{MODULES[m.module]}</td>
                    <td className="px-4 py-2">{MODULE_STATUS[m.status]}</td>
                    <td className="px-4 py-2 text-text-secondary">
                      {m.reasonCode && <p>{text(m.reasonCode, CODES)}</p>}
                      {m.limitations.length > 0 && <p className="text-xs">{m.limitations.map((l) => text(l, LIMITS)).join(' ')}</p>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {run.modules.filter((m) => m.module === 'ANOMALY').map((m) => (
            <AnomalyAnalysis key="anomaly" module={m} findings={run.findings} />
          ))}

          {TIERS.map(({ tier, title, note }) => (
            <div key={tier} aria-label={title} className="space-y-2">
              <h3 className="text-base font-semibold text-text-primary">{title}</h3>
              <p className="text-xs text-text-secondary">{note}</p>
              {tierFindings(tier).length === 0 ? (
                <p className="text-sm text-text-secondary">None.</p>
              ) : (
                <ul className="divide-y divide-border rounded-md border border-border">
                  {tierFindings(tier).map((f, i) => (
                    <li key={f.module + f.code + i} className="space-y-1 px-4 py-3 text-sm">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span>
                          <span className="font-medium">{MODULES[f.module]}: </span>
                          {text(f.code, CODES)}
                        </span>
                        {f.strength && <span className="rounded-pill bg-accent-light px-2.5 py-0.5 text-xs font-medium text-secondary">{f.strength.charAt(0) + f.strength.slice(1).toLowerCase()} (uncalibrated)</span>}
                      </div>
                      {typeof f.detail.comparedWith === 'string' && <p className="text-xs text-text-secondary">Compared with: {f.detail.comparedWith}</p>}
                      {f.references.map((r) => (
                        <p key={r.id + r.matchedOn} className="text-xs text-text-secondary">
                          {['BASELINE_RECORD', 'RECENT_RECORD', 'SAME_WINDOW'].includes(r.matchedOn) ? 'Earlier record compared' : 'Matching cheque record'}: <span className="font-mono">{r.id}</span>
                        </p>
                      ))}
                      {f.regions.length > 0 && (
                        <Button variant="secondary" className="!px-3 !py-1" onClick={() => void showOverlay(f)}>
                          Show region on the cheque
                        </Button>
                      )}
                    </li>
                  ))}
                </ul>
              )}
            </div>
          ))}

          {overlay && (
            <div className="space-y-2" aria-label="Region on the cheque">
              {imageNote && <p className="text-sm text-text-secondary">{imageNote}</p>}
              {imageUrl && (
                <div className="relative inline-block max-w-full">
                  <img src={imageUrl} alt="Cheque with the selected region outlined" className="max-w-full rounded-md border border-border" onLoad={(e) => setNatural({ w: e.currentTarget.naturalWidth, h: e.currentTarget.naturalHeight })} />
                  {natural && (
                    <svg className="pointer-events-none absolute inset-0 h-full w-full" viewBox={`0 0 ${natural.w} ${natural.h}`} preserveAspectRatio="none" aria-hidden="true">
                      {overlay.regions.map((r, i) => (
                        <rect key={i} data-testid="region-box" x={r.bbox[0]} y={r.bbox[1]} width={r.bbox[2] - r.bbox[0]} height={r.bbox[3] - r.bbox[1]} fill="none" stroke="#1d4ed8" strokeWidth={Math.max(3, natural.w / 400)} strokeDasharray="12 6" />
                      ))}
                    </svg>
                  )}
                </div>
              )}
            </div>
          )}

          <div className="rounded-md bg-surface-subtle px-4 py-3 text-sm text-text-secondary">
            <p className="font-medium text-text-primary">Shown beside the findings, not combined with them</p>
            <p>
              Reading confidence: {run.context?.ocrConfidence == null ? 'not available' : `${Math.round(run.context.ocrConfidence * 100)}%`}. Validation:{' '}
              {run.context?.validation ? `run ${run.context.validation.runNumber}, ${run.context.validation.overall.replace(/_/g, ' ').toLowerCase()}` : 'not run'}.
            </p>
          </div>
          {run.modulesNotAssessed && run.modulesNotAssessed.length > 0 && (
            <p className="text-xs text-text-secondary">
              Not assessed: {run.modulesNotAssessed.map((m) => `${MODULES[m.module as FraudModuleName] ?? m.module} (${text(m.reason, CODES)})`).join('; ')}
            </p>
          )}
        </>
      )}
    </section>
  )
}
