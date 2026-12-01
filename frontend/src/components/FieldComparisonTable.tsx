import { useEffect, useState } from 'react'
import { getFieldComparison, type ComparisonResult, type FieldComparison } from '../lib/api'

const TONE: Record<ComparisonResult, string> = {
  MATCH: 'bg-success-bg text-success',
  MISMATCH: 'bg-danger-bg text-danger',
  PARTIAL_MATCH: 'bg-warning-bg text-warning',
  NOT_AVAILABLE: 'bg-surface-subtle text-text-secondary',
  INCONCLUSIVE: 'bg-surface-subtle text-text-secondary',
}
const TEXT: Record<ComparisonResult, string> = { MATCH: 'Match', MISMATCH: 'Mismatch', PARTIAL_MATCH: 'Partial match', NOT_AVAILABLE: 'Not available', INCONCLUSIVE: 'Inconclusive' }

/**
 * What was extracted from this cheque next to the reference it was compared with. Every row names the basis of the extracted value (an OCR reading is never
 * presented as verified), the source of the reference and why the result came out as it did. "Not available" means no valid reference exists: it is not a pass.
 */
export function FieldComparisonTable({ chequeId, token, refreshKey }: { chequeId: string; token: string; refreshKey: number }) {
  const [data, setData] = useState<FieldComparison | null>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let alive = true
    getFieldComparison(token, chequeId)
      .then((d) => { if (alive) { setData(d); setError(null) } })
      .catch((e) => { if (alive) setError(e instanceof Error ? e.message : 'Could not load the field comparison.') })
    return () => { alive = false }
  }, [chequeId, token, refreshKey])

  if (error) return <p role="alert" className="text-sm text-danger">{error}</p>
  if (!data) return null
  return (
    <div className="space-y-2" aria-label="Field comparison">
      <h4 className="text-sm font-semibold text-text-primary">Extracted values compared with reference data</h4>
      <div className="overflow-x-auto rounded-md border border-border">
        <table className="w-full min-w-[720px] text-left text-sm">
          <thead>
            <tr className="border-b border-border bg-surface-subtle text-xs uppercase tracking-wide text-text-secondary">
              <th className="px-3 py-2 font-medium">Field</th><th className="px-3 py-2 font-medium">Extracted value</th><th className="px-3 py-2 font-medium">Reference value</th>
              <th className="px-3 py-2 font-medium">Result</th><th className="px-3 py-2 font-medium">Explanation</th>
            </tr>
          </thead>
          <tbody>
            {data.rows.map((r) => (
              <tr key={r.field} data-result={r.result} className="border-b border-border align-top last:border-b-0">
                <td className="px-3 py-2 font-medium">{r.field}</td>
                <td className="px-3 py-2">{r.extracted ?? <span className="italic text-text-secondary">not read</span>}<span className="block text-xs text-text-secondary">{r.extractedBasis}</span></td>
                <td className="px-3 py-2">{r.reference ?? <span className="italic text-text-secondary">none</span>}<span className="block text-xs text-text-secondary">{r.referenceSource}</span></td>
                <td className="px-3 py-2"><span className={`inline-block whitespace-nowrap rounded-pill px-2.5 py-0.5 text-xs font-medium ${TONE[r.result]}`}>{TEXT[r.result]}</span></td>
                <td className="px-3 py-2 text-text-secondary">{r.explanation}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="text-xs text-text-secondary">
        Reference data comes from {data.bankingSource === 'MOCK' ? 'the development mock banking records (fictional)' : data.bankingSource === 'NONE' ? 'no banking source (none is configured)' : 'the banking reference records'}, the operator&apos;s expected payee and the date policy. This is a comparison, not an approval, and does not replace the validation rules above.
      </p>
    </div>
  )
}
