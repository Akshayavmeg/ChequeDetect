import { useCallback, useEffect, useState } from 'react'
import { History } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { Button } from '../components/ui/Button'
import { EmptyState } from '../components/ui/EmptyState'
import { LoadingState } from '../components/ui/LoadingState'
import { ErrorBanner, PageHeader } from '../components/ui/PageHeader'
import { formatDateTime } from '../lib/datetime'
import { ApiError, listAuditLogs, type AuditPage } from '../lib/api'

/** ADMIN only (route guard and backend). Shows who did what and when; recorded values are deliberately not shown. */
export function AuditLogsPage() {
  const { token, logout } = useAuth()
  const [page, setPage] = useState(0)
  const [action, setAction] = useState('')
  const [entityType, setEntityType] = useState('')
  const [data, setData] = useState<AuditPage | null>(null)
  const [error, setError] = useState<string | null>(null)
  const load = useCallback(async () => {
    if (!token) return
    try { setError(null); setData(await listAuditLogs(token, page, action, entityType)) }
    catch (e) { if (e instanceof ApiError && e.status === 401) logout(); setError(e instanceof Error ? e.message : 'Could not load the audit log.') }
  }, [token, page, action, entityType, logout])
  useEffect(() => { void load() }, [load])
  const sel = 'rounded-sm border border-border bg-surface px-3 py-2 text-sm'
  return (
    <div>
      <PageHeader icon={History} title="Audit Logs" subtitle="Every recorded action, newest first. Entries are read-only." />
      <section className="cd-card p-5">
        <div className="mb-4 flex flex-wrap gap-3">
          <select aria-label="Filter by action" className={sel} value={action} onChange={(e) => { setPage(0); setAction(e.target.value) }}>
            <option value="">All actions</option>{data?.actions.map((a) => <option key={a} value={a}>{a}</option>)}
          </select>
          <select aria-label="Filter by entity type" className={sel} value={entityType} onChange={(e) => { setPage(0); setEntityType(e.target.value) }}>
          </select>
        </div>
        {error ? <ErrorBanner message={error} onRetry={() => void load()} /> : !data ? <LoadingState label="Loading audit log…" /> : data.content.length === 0 ? <EmptyState icon={History} title="No audit entries" description="Nothing matches these filters." /> : (
          <>
            <div className="overflow-x-auto">
              <table className="w-full min-w-[680px] text-sm">
                <thead><tr className="border-b border-border bg-surface-subtle text-left text-xs font-semibold uppercase tracking-wide text-text-secondary"><th className="px-4 py-3">When</th><th className="px-4 py-3">Action</th><th className="px-4 py-3">Entity</th><th className="px-4 py-3">By</th><th className="px-4 py-3">IP address</th></tr></thead>
                <tbody>{data.content.map((r) => (
                  <tr key={r.id} className="border-b border-border last:border-0">
                    <td className="whitespace-nowrap px-4 py-3 text-text-secondary">{formatDateTime(r.createdAt)}</td>
                    <td className="px-4 py-3 font-medium">{r.action}</td>
                    <td className="px-4 py-3">{r.entityType} <span className="font-mono text-[11px] text-text-secondary">{r.entityId.slice(0, 8)}</span></td>
                    <td className="px-4 py-3">{r.actor ?? 'system'}</td><td className="px-4 py-3 text-text-secondary">{r.ipAddress ?? '—'}</td>
                  </tr>))}</tbody>
              </table>
            </div>
            <div className="mt-4 flex items-center justify-between text-sm text-text-secondary">
              <span>Page {data.page + 1} of {Math.max(data.totalPages, 1)} · {data.totalElements} entries</span>
              <div className="flex gap-3"><Button variant="secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</Button><Button variant="secondary" disabled={page + 1 >= data.totalPages} onClick={() => setPage(page + 1)}>Next</Button></div>
            </div>
          </>
        )}
      </section>
    </div>
  )
}
