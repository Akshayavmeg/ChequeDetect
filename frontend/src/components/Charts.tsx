export const STATUS_COLORS: Record<string, string> = { OCR_COMPLETED: '#15803D', UPLOADED: '#1D5FC2', OCR_PROCESSING: '#93B4E8', OCR_FAILED: '#B91C1C' }
export const STATUS_NAMES: Record<string, string> = { OCR_COMPLETED: 'Read', UPLOADED: 'Uploaded', OCR_PROCESSING: 'Reading', OCR_FAILED: 'Read failed' }

export function TrendChart({ perDay }: { perDay: { day: string; count: number }[] }) {
  const W = 560, H = 190, P = 28
  const max = Math.max(1, ...perDay.map((d) => d.count))
  const x = (i: number) => P + (i * (W - 2 * P)) / Math.max(1, perDay.length - 1)
  const y = (v: number) => H - P - (v * (H - 2 * P)) / max
  const pts = perDay.map((d, i) => `${x(i)},${y(d.count)}`).join(' ')
  return (
    <svg viewBox={`0 0 ${W} ${H}`} role="img" aria-label="Cheques uploaded per day" className="w-full">
      {[0, 0.5, 1].map((t) => (
        <g key={t}><line x1={P} x2={W - P} y1={y(max * t)} y2={y(max * t)} stroke="#E3EAF3" /><text x={P - 6} y={y(max * t) + 4} textAnchor="end" fontSize="10" fill="#5B6B82">{Math.round(max * t)}</text></g>
      ))}
      <polyline points={`${P},${H - P} ${pts} ${W - P},${H - P}`} fill="#1D5FC2" opacity=".08" />
      <polyline points={pts} fill="none" stroke="#1D5FC2" strokeWidth="2.5" strokeLinejoin="round" />
      {perDay.map((d, i) => (
        <g key={d.day}>
          <circle cx={x(i)} cy={y(d.count)} r="4" fill="#fff" stroke="#1D5FC2" strokeWidth="2"><title>{`${d.day}: ${d.count} uploaded`}</title></circle>
          {(perDay.length <= 8 || i % Math.ceil(perDay.length / 7) === 0) && <text x={x(i)} y={H - 8} textAnchor="middle" fontSize="10" fill="#5B6B82">{d.day.slice(5)}</text>}
        </g>
      ))}
    </svg>
  )
}

export function Donut({ byStatus, total }: { byStatus: Record<string, number>; total: number }) {
  const R = 52, C = 2 * Math.PI * R
  let off = 0
  return (
    <svg viewBox="0 0 140 140" role="img" aria-label="Cheque status distribution" className="h-40 w-40 flex-none">
      <circle cx="70" cy="70" r={R} fill="none" stroke="#E3EAF3" strokeWidth="18" />
      {Object.keys(STATUS_NAMES).map((k) => {
        const n = byStatus[k] ?? 0
        if (!n) return null
        const len = (n / total) * C
        const el = <circle key={k} cx="70" cy="70" r={R} fill="none" stroke={STATUS_COLORS[k]} strokeWidth="18" strokeDasharray={`${len} ${C - len}`} strokeDashoffset={-off} transform="rotate(-90 70 70)"><title>{`${STATUS_NAMES[k]}: ${n}`}</title></circle>
        off += len
        return el
      })}
      <text x="70" y="68" textAnchor="middle" fontSize="22" fontWeight="700" fill="#0F1B2D">{total}</text>
      <text x="70" y="84" textAnchor="middle" fontSize="10" fill="#5B6B82">Total</text>
    </svg>
  )
}

export function StatusLegend({ byStatus }: { byStatus: Record<string, number> }) {
  return (
    <ul className="space-y-2 text-sm">
      {Object.entries(STATUS_NAMES).map(([k, label]) => (
        <li key={k} className="flex items-center gap-2"><span className="h-2.5 w-2.5 rounded-full" style={{ background: STATUS_COLORS[k] }} />{label} <span className="text-text-secondary">({byStatus[k] ?? 0})</span></li>
      ))}
    </ul>
  )
}

export function formatSeconds(s: number | null): string {
  if (s === null) return 'Unavailable'
  return s < 90 ? `${s.toFixed(1)} s` : `${(s / 60).toFixed(1)} min`
}
