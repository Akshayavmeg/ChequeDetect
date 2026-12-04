import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { AlertCircle, AlertTriangle, Loader2 } from 'lucide-react'
import { Button } from './ui/Button'
import { ChequeImageViewer, LABELS, type ImageState } from './ChequeImageViewer'
import { ConfirmationSection } from './ConfirmationSection'
import { DualOcrPanel } from './DualOcrPanel'
import { WorkflowProgress } from './WorkflowProgress'
import { EnhancementPanel } from './EnhancementPanel'
import { ReferForReview } from './ReferForReview'
import { FieldDetectionPanel } from './FieldDetectionPanel'
import { ProcessingProgress } from './ProcessingProgress'
import { ReferralStatus } from './ReferralStatus'
import { ValidationSection } from './ValidationSection'
import { fieldQuality, locateFields, type FieldLocation, type FieldQuality, type PageSize } from '../lib/fieldLocator'
import { ApiError, OCR_FIELD_KEYS, getOcr, startOcr, type OcrField, type OcrFieldKey, type OcrState, type Verification } from '../lib/api'

const VERIFICATION: Record<Verification, string> = {
  EVALUATED_RULE: 'Tested rule',
  PROXY_CONSISTENCY: 'Indicative',
  UNVERIFIED_HEURISTIC: 'Unverified – check the image',
}

const REASONS: Record<string, string> = {
  NO_TEXT_DETECTED: 'No text could be read from the file.',
  CHEQUE_NUMBER_NOT_FOUND: 'The cheque number could not be found.',
  CHEQUE_NUMBER_LOW_CONFIDENCE: 'The cheque number was read with low confidence.',
  CHEQUE_NUMBER_FROM_LONGER_DIGIT_RUN: 'The cheque number was taken from a longer digit sequence.',
  CANARA_CHEQUE_NUMBER_UNRELIABLE: 'Cheque-number reading is known to be unreliable for this bank’s layout.',
  IFSC_NOT_FOUND: 'No valid IFSC was found.',
  IFSC_LOW_CONFIDENCE: 'The IFSC was read with low confidence.',
  IFSC_MULTIPLE_CANDIDATES: 'More than one IFSC-like value was found.',
  BANK_UNKNOWN_OR_UNSUPPORTED: 'The bank is unknown or not supported yet.',
  PAYEE_NOT_DETECTED: 'The payee could not be read.',
  AMOUNT_NOT_DETECTED: 'The amount in figures could not be read.',
  AMOUNT_WORDS_NOT_DETECTED: 'The amount in words could not be read.',
  DATE_NOT_DETECTED: 'The date could not be read.',
  MULTI_PAGE_DOCUMENT: 'The file has several pages; check that the right page was read.',
}

const ERRORS: Record<string, string> = {
  AI_SERVICE_UNAVAILABLE: 'The reading service is not available right now.',
  AI_SERVICE_TIMEOUT: 'The reading service took too long to respond.',
  AI_SERVICE_ERROR: 'The reading service reported an error.',
  OCR_BUSY: 'The reading queue is full.',
  AI_RESPONSE_INVALID: 'The reading service returned a result that could not be accepted.',
  AI_REJECTED_UNREADABLE_FILE: 'The file could not be read. Try a clearer scan.',
  AI_REJECTED_TOO_MANY_PAGES: 'The PDF has too many pages.',
  AI_REJECTED_UNACCEPTABLE_IMAGE_SIZE: 'The image dimensions are not acceptable.',
}

const QUALITY: Record<FieldQuality, { label: string; dot: string; row: string }> = {
  EXTRACTED: { label: 'Extracted', dot: 'bg-[#15803d]', row: 'border-l-[#15803d]' },
  LOW_CONFIDENCE: { label: 'Low confidence', dot: 'bg-[#b45309]', row: 'border-l-[#b45309]' },
  UNAVAILABLE: { label: 'Not available', dot: 'bg-border-strong', row: 'border-l-transparent' },
}

/** Where a field is, in words. Highlights are only ever drawn for 'Outlined on the image'; every other answer is stated, never guessed. */
function locationText(quality: FieldQuality, loc: FieldLocation, image: ImageState, sized: boolean): string {
  if (quality === 'UNAVAILABLE') return '–'
  if (image === 'pdf') return 'Not shown (PDF file)'
  if (image === 'denied' || image === 'error') return 'Not shown (no image)'
  if (image === 'loading' || !sized) return 'Checking…'
  switch (loc.status) {
    case 'LOCATED': return loc.boxes.length > 1 ? `Outlined on the image (${loc.boxes.length} lines)` : 'Outlined on the image'
    case 'AMBIGUOUS': return `Location not identified (the value appears in ${loc.matches} places)`
    case 'NO_VALID_BOX': return 'Location not identified (no valid box for the matching line)'
    case 'NO_MATCH': return 'Location not identified (no matching text line)'
    default: return '–'
  }
}

function valueText(f: OcrField): string {
  if (f.status === 'DETECTED') return f.value ?? ''
  return f.status === 'UNSUPPORTED' ? 'Unknown / unsupported' : 'Not found'
}

interface Props {
  chequeId: string
  token: string
  canStart: boolean
  onChanged?: () => void
}

export function OcrResultPanel({ chequeId, token, canStart, onChanged }: Props) {
  const [state, setState] = useState<OcrState | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [starting, setStarting] = useState(false)
  const [confirmationsVersion, setConfirmationsVersion] = useState(0) // bumps when an operator confirmation changes
  const [dualVersion, setDualVersion] = useState(0) // bumps when a value was picked in the experimental comparison (reloads the confirmation list)
  const [imageState, setImageState] = useState<ImageState>('loading')
  const [pageSize, setPageSize] = useState<PageSize | null>(null) // the size of the image the highlights are drawn on
  const [active, setActive] = useState<OcrFieldKey | null>(null)
  const onImageState = useCallback((s: ImageState, size: PageSize | null) => { setImageState(s); setPageSize(size) }, [])

  const load = useCallback(async () => {
    try {
      setState(await getOcr(token, chequeId))
      setError(null)
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not load the reading result.')
    }
  }, [token, chequeId])

  useEffect(() => {
    void load()
  }, [load])

  const status = state?.status
  useEffect(() => {
    if (status !== 'OCR_PROCESSING') return
    const t = setTimeout(() => void load(), 2000)
    return () => clearTimeout(t)
  }, [status, state, load])

  const prev = useRef<string | undefined>(undefined)
  useEffect(() => {
    if (status && prev.current && prev.current !== status) onChanged?.() // refresh the list when the state moves on
    prev.current = status
  }, [status, onChanged])

  async function start() {
    setStarting(true)
    setError(null)
    try {
      await startOcr(token, chequeId)
    } catch (e) {
      // 409 means another run already holds it: just show its state
      if (!(e instanceof ApiError && e.status === 409)) setError(e instanceof Error ? e.message : 'Could not start reading this cheque.')
    } finally {
      setStarting(false)
      await load()
      onChanged?.()
    }
  }

  const result = state?.status === 'OCR_COMPLETED' ? state.result : null
  const locations = useMemo(() => (result ? locateFields(result, pageSize) : null), [result, pageSize])

  if (!state && !error) return <p className="text-sm text-text-secondary">Loading…</p>

  return (
    <div className="space-y-4">
      {error && (
        <div role="alert" className="flex items-start gap-2 rounded-md bg-danger-bg px-4 py-3 text-sm text-danger">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{error}</span>
        </div>
      )}

      <WorkflowProgress chequeId={chequeId} token={token} ocrStatus={state?.status ?? 'UPLOADED'} refreshKey={dualVersion * 1000 + confirmationsVersion} />
      <ProcessingProgress chequeId={chequeId} token={token} refreshKey={`${status}|${dualVersion}|${confirmationsVersion}`} onRetryOcr={canStart ? start : undefined} />

      {state?.status === 'UPLOADED' && (
        <div className="space-y-3">
          <p className="text-sm text-text-secondary">This cheque has not been read yet.</p>
          {canStart && <Button onClick={start} loading={starting}>Read cheque</Button>}
        </div>
      )}

      {state?.status === 'OCR_PROCESSING' && (
        <p className="flex items-center gap-2 text-sm text-text-secondary" aria-live="polite">
          <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" /> Reading the cheque… this can take up to a minute.
        </p>
      )}

      {state?.status === 'OCR_FAILED' && (
        <div className="space-y-3">
          <div role="alert" className="flex items-start gap-2 rounded-md bg-danger-bg px-4 py-3 text-sm text-danger">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <span>{(state.errorCode && ERRORS[state.errorCode]) || 'The cheque could not be read.'}</span>
          </div>
          {canStart && state.retryable && <Button variant="secondary" onClick={start} loading={starting}>Retry</Button>}
        </div>
      )}

      {state?.status === 'OCR_COMPLETED' && state.result && (
        <>
          <div className="grid grid-cols-1 gap-4">
          <div className="min-w-0 space-y-4">
          {state.result.manualReview.recommended && (
            <div role="alert" className="rounded-md bg-warning-bg px-4 py-3 text-sm text-warning">
              <p className="flex items-center gap-2 font-semibold">
                <AlertTriangle className="h-4 w-4" aria-hidden="true" /> Manual review recommended
              </p>
              <ul className="mt-2 list-disc space-y-1 pl-5">
                {state.result.manualReview.reasons.map((r) => (
                  <li key={r}>{REASONS[r] ?? r}</li>
                ))}
              </ul>
            </div>
          )}
          <ChequeImageViewer chequeId={chequeId} token={token} result={state.result} locations={locations!} activeField={active} onImageState={onImageState} />
          </div>
          <div className="min-w-0 space-y-4">
          <div className="overflow-x-auto rounded-md border border-border">
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-border bg-surface-subtle text-left text-xs uppercase tracking-wide text-text-secondary">
                  <th className="px-4 py-2 font-medium">Field</th>
                  <th className="px-4 py-2 font-medium">Status</th>
                  <th className="px-4 py-2 font-medium">Value</th>
                  <th className="px-4 py-2 font-medium">Location on the cheque</th>
                  <th className="px-4 py-2 text-right font-medium">Reading confidence</th>
                  <th className="px-4 py-2 font-medium">Basis</th>
                </tr>
              </thead>
              <tbody>
                {OCR_FIELD_KEYS.map((k) => {
                  const f = state.result!.fields[k]
                  const q = fieldQuality(f.status, f.confidence)
                  const style = QUALITY[q]
                  return (
                    <tr
                      key={k}
                      data-quality={q}
                      className={`border-b border-l-4 border-border last:border-b-0 ${style.row} ${active === k ? 'bg-surface-subtle' : ''}`}
                      onMouseEnter={() => setActive(k)}
                      onMouseLeave={() => setActive(null)}
                    >
                      <td className="px-4 py-2 font-medium">{LABELS[k]}</td>
                      <td className="px-4 py-2 whitespace-nowrap">
                        <span className="inline-flex items-center gap-1.5">
                          <span aria-hidden="true" className={`inline-block h-2.5 w-2.5 rounded-full ${style.dot}`} /> {style.label}
                        </span>
                      </td>
                      <td className={`px-4 py-2 ${f.status === 'DETECTED' ? '' : 'text-text-secondary italic'}`}>{valueText(f)}</td>
                      <td className="px-4 py-2 text-xs text-text-secondary">{locationText(q, locations![k], imageState, pageSize != null)}</td>
                      <td className="px-4 py-2 text-right">{f.confidence == null ? '–' : `${Math.round(f.confidence * 100)}%`}</td>
                      <td className="px-4 py-2 text-text-secondary">{VERIFICATION[f.verification]}</td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
          <p className="text-xs text-text-secondary">
            An outline marks the text line a value was read from, so it can be wider than the value. Low confidence means a reading confidence below 90%.
            Reading confidence is not a fraud score. Overall mean line confidence:{' '}
            {state.result.ocrConfidence == null ? '–' : `${Math.round(state.result.ocrConfidence * 100)}%`} · {state.result.regions.length} text regions ·
            page {state.result.selectedPage} of {state.result.pageCount}. Only the cheque number and IFSC come from rules tested on sample cheques; every
            other value is unverified.
          </p>
          </div>
          </div>
          <div className="grid grid-cols-1 items-start gap-4 xl:grid-cols-2 [&>*]:min-w-0">
          <div className="min-w-0 space-y-4">
          <ConfirmationSection key={dualVersion} chequeId={chequeId} token={token} canWrite={canStart} onChanged={() => setConfirmationsVersion((v) => v + 1)} />
          </div>
          <div className="min-w-0 space-y-4">
          <DualOcrPanel chequeId={chequeId} token={token} canWrite={canStart} onChanged={() => { setDualVersion((v) => v + 1); setConfirmationsVersion((v) => v + 1) }} />
          <EnhancementPanel chequeId={chequeId} token={token} canWrite={canStart} onChanged={() => { setDualVersion((v) => v + 1); setConfirmationsVersion((v) => v + 1) }} />
          <ReferralStatus chequeId={chequeId} token={token} />
          <FieldDetectionPanel chequeId={chequeId} token={token} canWrite={canStart} />
          {canStart && <ReferForReview chequeId={chequeId} token={token} />}
          </div>
          </div>
          {/* the Validation section spans the full content width, below the two-column panels */}
          <ValidationSection key={chequeId} chequeId={chequeId} token={token} canRun={canStart} refreshKey={confirmationsVersion} />
        </>
      )}
    </div>
  )
}
