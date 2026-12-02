import { useCallback, useEffect, useState } from 'react'
import { ShieldAlert } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { DecisionPanel } from '../components/DecisionPanel'
import { FraudWorkspace } from '../components/FraudWorkspace'
import { useSearchParams } from 'react-router-dom'
import { Button } from '../components/ui/Button'
import { Card, CardHeader } from '../components/ui/Card'
import { EmptyState } from '../components/ui/EmptyState'
import { canComputeRecommendation, canRunFraudAnalysis, canViewRecommendation } from '../lib/permissions'
import { ErrorBanner, PageHeader } from '../components/ui/PageHeader'
import { LoadingState } from '../components/ui/LoadingState'
import { formatDateTime } from '../lib/datetime'
import { ApiError, listCheques, type ChequePage, type ChequeRecord } from '../lib/api'

/** ADMIN and REVIEWER only (route guard + backend authorisation). Investigation aid: indicators are not proof and not a decision. */
export function FraudAnalysisPage() {
  const { token, user, logout } = useAuth()
  const [records, setRecords] = useState<ChequePage | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)
  const [selected, setSelected] = useState<ChequeRecord | null>(null)
  const [params] = useSearchParams()
  const wanted = params.get('cheque')
  const caseId = params.get('case')

  const load = useCallback(async () => {
    if (!token) return
    setLoading(true)
    try {
      setRecords(await listCheques(token, 0, 20))
      setError(null)
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) logout()
      setError(e instanceof Error ? e.message : 'Could not load cheques.')
    } finally {
      setLoading(false)
    }
  }, [token, logout])

  useEffect(() => {
    void load()
  }, [load])

  const analysable = records?.content.filter((c) => c.status === 'OCR_COMPLETED') ?? []
  useEffect(() => { // arriving from Validation: open the cheque named in the link
    if (wanted && records && !selected) { const c = records.content.find((x) => x.chequeId === wanted); if (c) setSelected(c) }
  }, [wanted, records, selected])
  const canRun = canRunFraudAnalysis(user?.role)

  return (
    <div className="space-y-6">
      <PageHeader icon={ShieldAlert} title="Fraud Detection" subtitle="Tampering, duplicate cheque, signature mismatch and unusual patterns. An investigation aid. Findings are facts, uncalibrated indicators and inconclusive results. They are not proof of fraud and they are not a decision." />

      <Card>
        <CardHeader title="Cheques ready for analysis" />
        {loading && !records ? (
          <LoadingState label="Loading cheques…" />
        ) : error ? (
          <ErrorBanner message={error} onRetry={() => void load()} />
        ) : analysable.length === 0 ? (
          <EmptyState title="No cheques ready" description="Cheques appear here once their text has been read." />
        ) : (
          <ul className="divide-y divide-border">
            {analysable.map((c) => (
              <li key={c.chequeId} className={`flex flex-wrap items-center justify-between gap-2 px-2 py-3 text-sm hover:bg-accent-light/50 ${selected?.chequeId === c.chequeId ? 'bg-accent-light' : ''}`}>
                <span>
                  <span className="font-medium">{c.originalFilename}</span>{' '}
                  <span className="text-text-secondary">· {formatDateTime(c.uploadedAt)}</span>
                </span>
                <Button variant="secondary" className="!px-3 !py-1.5" onClick={() => setSelected(c)} aria-label={`Open analysis for ${c.originalFilename}`}>
                  Open
                </Button>
              </li>
            ))}
          </ul>
        )}
      </Card>

      {selected && token && (
        <Card>
          <CardHeader title={`Analysis: ${selected.originalFilename}`} />
          <FraudWorkspace key={selected.chequeId} chequeId={selected.chequeId} token={token} canRun={canRun} caseId={caseId} />
        </Card>
      )}

      {selected && token && canViewRecommendation(user?.role) && (
        <Card>
          <CardHeader title="Recommendation" />
          <DecisionPanel key={selected.chequeId} chequeId={selected.chequeId} token={token} canRun={canComputeRecommendation(user?.role)} />
        </Card>
      )}
    </div>
  )
}
