import { useEffect, useState } from 'react'
import {
  getAnalysisStages,
  getConfirmations,
  getDualOcr,
  getDualOcrStatus,
  getFraudReferral,
  getValidation,
  type OcrStatus,
  type StageState,
} from '../lib/api'

type Shown = StageState | 'UNAVAILABLE'
interface Stage { id: string; label: string; status: Shown; note?: string }

const STATUS_TEXT: Record<Shown, string> = {
  PENDING: 'Pending',
  PROCESSING: 'Processing',
  COMPLETED: 'Completed',
  FAILED: 'Failed',
  DISABLED: 'Disabled',
  INSUFFICIENT_DATA: 'Insufficient data',
  NOT_ASSESSED: 'Not assessed',
  UNAVAILABLE: 'Unavailable',
}
const TONE: Record<Shown, string> = {
  PENDING: 'bg-surface-subtle text-text-secondary',
  PROCESSING: 'bg-accent-light text-secondary',
  COMPLETED: 'bg-success-bg text-success',
  FAILED: 'bg-danger-bg text-danger',
  DISABLED: 'bg-surface-subtle text-text-secondary',
  INSUFFICIENT_DATA: 'bg-warning-bg text-warning',
  NOT_ASSESSED: 'bg-warning-bg text-warning',
  UNAVAILABLE: 'bg-surface-subtle text-text-secondary',
}

const ocrStage = (s: OcrStatus): Shown => (s === 'OCR_COMPLETED' ? 'COMPLETED' : s === 'OCR_FAILED' ? 'FAILED' : s === 'OCR_PROCESSING' ? 'PROCESSING' : 'PENDING')
const settled = (st: Shown) => st !== 'PROCESSING' && st !== 'PENDING'

/**
 * The cheque's pipeline, each stage showing what is actually stored (nothing is inferred as "done"). Status only: M6/M7 evidence stays with the
 * roles that may read it. A stage that cannot be read shows "Unavailable", never a guess.
 */
export function WorkflowProgress({ chequeId, token, ocrStatus, refreshKey }: { chequeId: string; token: string; ocrStatus: OcrStatus; refreshKey: number }) {
  const [stages, setStages] = useState<Stage[]>([])

  useEffect(() => {
    let alive = true
    let timer: ReturnType<typeof setTimeout> | undefined
    async function load() {
      const ocr = ocrStage(ocrStatus)
      const done = ocr === 'COMPLETED'
      const safe = async <T,>(f: () => Promise<T>): Promise<T | null> => { try { return await f() } catch { return null } }
      const [dualFlag, conf, val, an, ref] = await Promise.all([
        safe(() => getDualOcrStatus(token)),
        done ? safe(() => getConfirmations(token, chequeId)) : Promise.resolve(null),
        done ? safe(() => getValidation(token, chequeId)) : Promise.resolve(null),
        safe(() => getAnalysisStages(token, chequeId)),
        safe(() => getFraudReferral(token, chequeId)),
      ])
      const dual = dualFlag?.enabled && done ? await safe(() => getDualOcr(token, chequeId)) : null
      const confirmed = conf ? conf.fields.filter((f) => f.field !== 'EXPECTED_PAYEE' && f.current != null).length : 0
      const m5: Shown = !done ? 'PENDING' : val == null ? 'UNAVAILABLE' : val.status === 'COMPLETED' ? 'COMPLETED' : val.status === 'FAILED' ? 'FAILED' : 'PENDING'
      const out: Stage[] = [
        { id: 'upload', label: 'Upload', status: 'COMPLETED' },
        { id: 'ocr', label: 'PaddleOCR extraction', status: ocr },
        { id: 'dual', label: 'Optional Dual-OCR', status: !dualFlag ? 'UNAVAILABLE' : !dualFlag.enabled ? 'DISABLED' : dual?.status === 'COMPLETED' ? 'COMPLETED' : dual?.status === 'FAILED' ? 'FAILED' : 'PENDING', note: dualFlag?.enabled && dual?.status !== 'COMPLETED' ? 'only if you need it' : undefined },
        { id: 'confirm', label: 'Operator confirmation', status: !done ? 'PENDING' : conf == null ? 'UNAVAILABLE' : confirmed >= 8 ? 'COMPLETED' : confirmed > 0 ? 'PROCESSING' : 'PENDING', note: done && conf ? `${confirmed} of 8 fields` : undefined },
        { id: 'm5', label: 'M5 banking validation', status: m5 },
        { id: 'm6', label: 'M6 evidence analysis', status: an ? an.m6.status : 'UNAVAILABLE', note: an?.m6.reason ?? undefined },
        { id: 'm7', label: 'M7 anomaly analysis', status: an ? an.m7.status : 'UNAVAILABLE', note: an?.m7.reason ?? undefined },
        { id: 'm9', label: 'M9 manual review (when required)', status: !ref ? 'UNAVAILABLE' : ref.status === 'REFERRED_FOR_REVIEW' ? 'PROCESSING' : 'PENDING', note: ref?.status === 'REFERRED_FOR_REVIEW' ? 'awaiting a reviewer' : 'not required so far' },
      ]
      if (!alive) return
      setStages(out)
      if (out.some((s) => s.status === 'PROCESSING' && s.id !== 'confirm' && s.id !== 'm9') || (an && an.autoAfterValidation && m5 === 'COMPLETED' && !settled(an.m6.status) && an.m6.status !== 'DISABLED')) {
        timer = setTimeout(() => void load(), 4000)
      }
    }
    void load()
    return () => {
      alive = false
      if (timer) clearTimeout(timer)
    }
  }, [chequeId, token, ocrStatus, refreshKey])

  if (stages.length === 0) return null
  return (
    <nav aria-label="Cheque workflow" className="cd-panel">
      <h3 className="text-base font-semibold text-text-primary">Workflow</h3>
      <ol className="grid gap-2 sm:grid-cols-2 xl:grid-cols-4">
        {stages.map((s, i) => (
          <li key={s.id} data-stage={s.id} data-status={s.status} className="flex items-start gap-3 rounded-md border border-border bg-surface px-3 py-2 text-sm">
            <span aria-hidden="true" className="mt-0.5 flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-primary text-xs font-semibold text-white">{i + 1}</span>
            <span className="min-w-0">
              <span className="block font-medium">{s.label}</span>
              <span className={`mt-1 inline-block rounded-pill px-2 py-0.5 text-xs font-medium ${TONE[s.status]}`}>{STATUS_TEXT[s.status]}</span>
              {s.note && <span className="ml-2 text-xs text-text-secondary">{s.note.replaceAll('_', ' ').toLowerCase()}</span>}
            </span>
          </li>
        ))}
      </ol>
    </nav>
  )
}
