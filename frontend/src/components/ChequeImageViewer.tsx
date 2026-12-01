import { useEffect, useRef, useState } from 'react'
import { AlertCircle, FileText, Loader2, ZoomIn, ZoomOut } from 'lucide-react'
import { Button } from './ui/Button'
import { ApiError, fetchChequeImage, type OcrExtraction, type OcrFieldKey } from '../lib/api'
import { fieldQuality, type FieldLocation, type PageSize } from '../lib/fieldLocator'

/**
 * The uploaded cheque image with the extracted fields outlined on top of it.
 *
 * The image is shown exactly as uploaded (fetched with the user's token from the audited endpoint, never modified, never re-encoded). The outlines
 * are a separate SVG layer drawn in the IMAGE'S OWN PIXEL COORDINATES (viewBox = natural width x height) and stretched with the image, so they stay
 * aligned at any window size or zoom: zooming only changes the CSS width of one wrapper that holds both layers. Only fields whose location was
 * identified uniquely are outlined (see fieldLocator); nothing is estimated. OCR reading confidence is shown here only as the outline style: it is
 * not a fraud score.
 */

export const LABELS: Record<OcrFieldKey, string> = {
  chequeNumber: 'Cheque number',
  bankName: 'Bank',
  ifsc: 'IFSC',
  accountNumber: 'Account number',
  payeeName: 'Payee',
  amountNumeric: 'Amount (figures)',
  amountWords: 'Amount (words)',
  chequeDate: 'Cheque date',
}

export type ImageState = 'loading' | 'ready' | 'pdf' | 'denied' | 'error'

const ZOOMS = [50, 75, 100, 150, 200, 300]

// light green fill with a darker green border for extracted fields; light amber with a dashed darker border for low-confidence fields
const STYLE = {
  EXTRACTED: { fill: 'rgba(134, 239, 172, 0.35)', stroke: '#15803d', dash: undefined as string | undefined },
  LOW_CONFIDENCE: { fill: 'rgba(252, 211, 77, 0.38)', stroke: '#b45309', dash: '6 4' },
}

interface Props {
  chequeId: string
  token: string
  result: OcrExtraction
  locations: Record<OcrFieldKey, FieldLocation>
  activeField: OcrFieldKey | null
  onImageState: (state: ImageState, size: PageSize | null) => void
}

export function ChequeImageViewer({ chequeId, token, result, locations, activeField, onImageState }: Props) {
  const [state, setState] = useState<ImageState>('loading')
  const [url, setUrl] = useState<string | null>(null)
  const [natural, setNatural] = useState<PageSize | null>(null)
  const [zoom, setZoom] = useState(100)
  const urlRef = useRef<string | null>(null)
  const report = useRef(onImageState)
  report.current = onImageState

  useEffect(() => {
    let alive = true
    setState('loading'); setUrl(null); setNatural(null); setZoom(100)
    report.current('loading', null)
    fetchChequeImage(token, chequeId)
      .then((blob) => {
        if (!alive) return
        if (blob.type === 'application/pdf') { setState('pdf'); report.current('pdf', null); return }
        const u = URL.createObjectURL(blob)
        urlRef.current = u
        setUrl(u)
        setState('ready')
      })
      .catch((e) => {
        if (!alive) return
        const s = e instanceof ApiError && e.status === 403 ? 'denied' : 'error'
        setState(s); report.current(s, null)
      })
    return () => {
      alive = false
      if (urlRef.current) { URL.revokeObjectURL(urlRef.current); urlRef.current = null }
    }
  }, [chequeId, token])

  const keys = Object.keys(locations) as OcrFieldKey[]
  const drawn = natural
    ? keys.flatMap((k) => {
        const quality = fieldQuality(result.fields[k].status, result.fields[k].confidence)
        return locations[k].status === 'LOCATED' && quality !== 'UNAVAILABLE' ? locations[k].boxes.map((b, i) => ({ k, i, b, quality })) : []
      })
    : []

  return (
    <section aria-label="Cheque image" className="space-y-2">
      {state === 'loading' && (
        <p className="flex items-center gap-2 text-sm text-text-secondary" aria-live="polite">
          <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" /> Loading the cheque image…
        </p>
      )}
      {state === 'pdf' && (
        <p role="status" className="flex items-start gap-2 rounded-md bg-surface-subtle px-4 py-3 text-sm text-text-secondary">
          <FileText className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>This file is a PDF. The extracted details are listed below, but they cannot be outlined on the page here.</span>
        </p>
      )}
      {state === 'denied' && (
        <p role="status" className="flex items-start gap-2 rounded-md bg-surface-subtle px-4 py-3 text-sm text-text-secondary">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>The image is not available to your account (an operator can view only the cheques they uploaded). The extracted details are listed below.</span>
        </p>
      )}
      {state === 'error' && (
        <p role="status" className="flex items-start gap-2 rounded-md bg-surface-subtle px-4 py-3 text-sm text-text-secondary">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>The cheque image could not be loaded. The extracted details are listed below.</span>
        </p>
      )}

      {state === 'ready' && url && (
        <>
          <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-text-secondary">
            <ul className="flex flex-wrap items-center gap-3" aria-label="Legend">
              <li className="flex items-center gap-1.5">
                <span aria-hidden="true" className="inline-block h-3 w-5 rounded-sm border-2" style={{ background: STYLE.EXTRACTED.fill, borderColor: STYLE.EXTRACTED.stroke }} /> Extracted
              </li>
              <li className="flex items-center gap-1.5">
                <span aria-hidden="true" className="inline-block h-3 w-5 rounded-sm border-2 border-dashed" style={{ background: STYLE.LOW_CONFIDENCE.fill, borderColor: STYLE.LOW_CONFIDENCE.stroke }} /> Low confidence
              </li>
              <li>No outline: location not identified</li>
            </ul>
            <div className="flex items-center gap-1" role="group" aria-label="Zoom">
              <Button variant="secondary" className="!px-2 !py-1" aria-label="Zoom out" disabled={zoom <= ZOOMS[0]} onClick={() => setZoom(ZOOMS[Math.max(0, ZOOMS.indexOf(zoom) - 1)])}>
                <ZoomOut className="h-4 w-4" aria-hidden="true" />
              </Button>
              <span className="min-w-12 text-center" aria-live="polite">{zoom}%</span>
              <Button variant="secondary" className="!px-2 !py-1" aria-label="Zoom in" disabled={zoom >= ZOOMS[ZOOMS.length - 1]} onClick={() => setZoom(ZOOMS[Math.min(ZOOMS.length - 1, ZOOMS.indexOf(zoom) + 1)])}>
                <ZoomIn className="h-4 w-4" aria-hidden="true" />
              </Button>
              <Button variant="secondary" className="!px-2 !py-1" aria-label="Fit to width" disabled={zoom === 100} onClick={() => setZoom(100)}>Fit</Button>
            </div>
          </div>

          <div className="max-h-[32rem] overflow-auto rounded-md border border-border bg-surface-subtle" data-testid="image-scroll">
            <div className="relative" style={{ width: `${zoom}%` }} data-testid="image-wrapper">
              <img
                src={url}
                alt="The uploaded cheque, with the extracted fields outlined"
                className="block h-auto w-full select-none"
                style={{ imageOrientation: 'from-image' }}
                draggable={false}
                onLoad={(e) => {
                  const size = { width: e.currentTarget.naturalWidth, height: e.currentTarget.naturalHeight }
                  if (size.width > 0 && size.height > 0) { setNatural(size); report.current('ready', size) }
                }}
                onError={() => { setState('error'); report.current('error', null) }}
              />
              {natural && (
                <svg
                  data-testid="highlight-layer"
                  className="pointer-events-none absolute inset-0 h-full w-full"
                  viewBox={`0 0 ${natural.width} ${natural.height}`}
                  preserveAspectRatio="none"
                  aria-hidden="true"
                >
                  {drawn.map(({ k, i, b, quality }) => {
                    const s = STYLE[quality as 'EXTRACTED' | 'LOW_CONFIDENCE']
                    const active = activeField === k
                    return (
                      <rect
                        key={`${k}-${i}`}
                        data-testid="field-box"
                        data-field={k}
                        data-quality={quality}
                        x={b[0]}
                        y={b[1]}
                        width={b[2] - b[0]}
                        height={b[3] - b[1]}
                        rx={2}
                        fill={s.fill}
                        stroke={s.stroke}
                        strokeWidth={active ? 4 : 2}
                        strokeDasharray={s.dash}
                        vectorEffect="non-scaling-stroke"
                      >
                        <title>{`${LABELS[k]}: ${quality === 'LOW_CONFIDENCE' ? 'low confidence' : 'extracted'}`}</title>
                      </rect>
                    )
                  })}
                </svg>
              )}
            </div>
          </div>
        </>
      )}
    </section>
  )
}
