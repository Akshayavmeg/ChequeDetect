import { useCallback, useEffect, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { ArrowLeft, FileSearch } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { OcrResultPanel } from '../components/OcrResultPanel'
import { Badge } from '../components/ui/Badge'
import { LoadingState } from '../components/ui/LoadingState'
import { ErrorBanner, PageHeader } from '../components/ui/PageHeader'
import { ApiError, getCheque, type ChequeRecord } from '../lib/api'
import { ReviewerDecision } from '../components/ReviewerDecision'
import { DeleteChequeDialog } from '../components/DeleteChequeDialog'
import { AssessmentReportView, SubmitAssessmentReport } from '../components/AssessmentReportView'
import { Button } from '../components/ui/Button'
import { FraudEvidencePanel } from '../components/FraudEvidencePanel'
import { canProcessCheques } from '../lib/permissions'
import { formatDateTime } from '../lib/datetime'
import { formatBytes } from '../lib/uploadValidation'

/** One cheque end to end: image, readings, confirmations, validation, referral. The record is re-read whenever the panel reports a change, so the status badge never goes stale. */
export function ChequeDetailPage() {
  const { id = '' } = useParams()
  const { token, user, logout } = useAuth()
  const canStart = canProcessCheques(user?.role)
  const [cheque, setCheque] = useState<ChequeRecord | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [deleting, setDeleting] = useState(false)
  const navigate = useNavigate()

  const load = useCallback(async () => {
    if (!token) return
    try { setError(null); setCheque(await getCheque(token, id)) }
    catch (e) { if (e instanceof ApiError && e.status === 401) logout(); setError(e instanceof ApiError && e.status === 404 ? 'This cheque does not exist.' : e instanceof Error ? e.message : 'Could not load the cheque.') }
  }, [token, id, logout])
  useEffect(() => { void load() }, [load])

  return (
    <div>
      <Link to="/cheques" className="mb-3 inline-flex items-center gap-1 text-sm text-secondary hover:underline"><ArrowLeft className="h-4 w-4" aria-hidden="true" /> All cheques</Link>
      {error ? <ErrorBanner message={error} onRetry={() => void load()} /> : !cheque || !token ? <LoadingState label="Loading cheque…" /> : (
        <>
          <PageHeader icon={FileSearch} title={cheque.originalFilename} subtitle={`Reference ${cheque.chequeId} · ${formatBytes(cheque.fileSizeBytes)} · uploaded by ${cheque.uploadedBy} on ${formatDateTime(cheque.uploadedAt)}`} actions={<div className="flex items-center gap-2"><Badge status={cheque.status as 'UPLOADED'} />{user?.role === 'OPERATOR' && cheque.uploadedBy === user.username && <Button variant="secondary" onClick={() => setDeleting(true)}>Delete Cheque</Button>}</div>} />
          {deleting && <DeleteChequeDialog chequeId={cheque.chequeId} name={cheque.originalFilename} token={token} onClose={() => setDeleting(false)} onDeleted={() => navigate('/cheques')} />}
          {user?.role === 'REVIEWER' && cheque.status === 'OCR_COMPLETED' && (
            <div className="mb-4"><ReviewerDecision chequeId={cheque.chequeId} token={token} me={user.username} /></div>
          )}
          <section className="cd-card p-5">
            <OcrResultPanel chequeId={cheque.chequeId} token={token} canStart={canStart} onChanged={() => void load()} />
          </section>
          {user?.role === 'OPERATOR' && cheque.uploadedBy === user.username && cheque.status === 'OCR_COMPLETED' && <SubmitAssessmentReport chequeId={cheque.chequeId} token={token} />}
          {(user?.role === 'REVIEWER' || user?.role === 'ADMIN') && <div className="mt-4"><AssessmentReportView chequeId={cheque.chequeId} token={token} /></div>}
          {(user?.role === 'REVIEWER' || user?.role === 'ADMIN') && (
            <section className="mt-4" aria-label="M6 risk indicators and M7 anomaly analysis">
              <FraudEvidencePanel key={cheque.chequeId} chequeId={cheque.chequeId} token={token} canRun={user.role === 'REVIEWER'} />
            </section>
          )}
        </>
      )}
    </div>
  )
}
