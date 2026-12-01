import { useCallback, useEffect, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { Search } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { ChequeTable, STATUS_FILTERS } from '../components/ChequeTable'
import { Button } from '../components/ui/Button'
import { EmptyState } from '../components/ui/EmptyState'
import { LoadingState } from '../components/ui/LoadingState'
import { ApiError, listCheques, type ChequePage } from '../lib/api'

const PAGE_SIZE = 100 // filtering is done in the browser over this window; paging steps through older cheques

/** All uploaded cheques with their reading status. Search (also fed by the header search via ?q=) and status filter work on the loaded page. */
export function ChequeProcessingPage() {
  const { token, logout } = useAuth()
  const [params, setParams] = useSearchParams()
  const q = params.get('q') ?? ''
  const [status, setStatus] = useState('ALL')
  const [page, setPage] = useState(0)
  const [data, setData] = useState<ChequePage | null>(null)
  const [error, setError] = useState<string | null>(null)

  const load = useCallback(async () => {
    if (!token) return
    try { setError(null); setData(await listCheques(token, page, PAGE_SIZE)) }
    catch (e) { if (e instanceof ApiError && e.status === 401) logout(); setError(e instanceof Error ? e.message : 'Could not load cheques.') }
  }, [token, page, logout])
  useEffect(() => {
    void load()
    const refresh = () => { if (document.visibilityState === 'visible') void load() } // pick up changes made elsewhere without a manual reload
    document.addEventListener('visibilitychange', refresh)
    window.addEventListener('focus', refresh)
    return () => { document.removeEventListener('visibilitychange', refresh); window.removeEventListener('focus', refresh) }
  }, [load])

  const term = q.trim().toLowerCase()
  const rows = (data?.content ?? []).filter((r) =>
    (status === 'ALL' || r.status === status) &&
    (!term || [r.originalFilename, r.chequeId, r.uploadedBy].some((v) => v.toLowerCase().includes(term))))

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-[26px] font-bold text-text-primary">Cheque Processing</h1>
        <p className="mt-1 text-sm text-text-secondary">Every uploaded cheque and where it is in processing. Open a cheque to review what was read.</p>
      </div>
      <section className="cd-card p-5">
        <div className="mb-4 flex flex-wrap items-center gap-3">
          <div className="relative min-w-[220px] flex-1">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-text-secondary" aria-hidden="true" />
            <input aria-label="Filter cheques" value={q} onChange={(e) => setParams(e.target.value ? { q: e.target.value } : {}, { replace: true })} placeholder="Filter by file name, cheque ID or uploader" className="w-full rounded-sm border border-border bg-surface-subtle py-2 pl-9 pr-3 text-sm focus:border-secondary focus:outline-none focus:ring-2 focus:ring-secondary/20" />
          </div>
          <div className="flex flex-wrap items-center gap-1 rounded-sm bg-surface-subtle p-1" role="group" aria-label="Status filter">
            {STATUS_FILTERS.map((f) => (
              <button key={f.id} type="button" aria-pressed={status === f.id} onClick={() => setStatus(f.id)} className={`rounded-sm px-3 py-1.5 text-xs font-medium ${status === f.id ? 'bg-secondary text-white' : 'text-text-secondary hover:bg-border'}`}>{f.label}</button>
            ))}
          </div>
        </div>
        {error ? (
          <div role="alert" className="flex items-center justify-between rounded-md bg-danger-bg px-4 py-3 text-sm text-danger">{error}<button className="font-semibold underline" onClick={() => void load()}>Retry</button></div>
        ) : !data ? <LoadingState label="Loading cheques…" /> : rows.length === 0 ? (
          <EmptyState title="No cheques match" description={data.content.length === 0 ? 'Uploaded cheques will appear here.' : 'Try a different search or status.'} />
        ) : <ChequeTable rows={rows} />}
        {data && (
          <div className="mt-4 flex items-center justify-between text-sm text-text-secondary">
            <span>Page {data.page + 1} of {Math.max(data.totalPages, 1)} · {data.totalElements} total</span>
            <div className="flex gap-3">
              <Button variant="secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</Button>
              <Button variant="secondary" disabled={page + 1 >= data.totalPages} onClick={() => setPage(page + 1)}>Next</Button>
            </div>
          </div>
        )}
      </section>
    </div>
  )
}
