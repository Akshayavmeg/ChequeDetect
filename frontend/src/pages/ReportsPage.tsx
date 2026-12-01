import { useCallback, useEffect, useState } from 'react'
import { BarChart3 } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { Donut, StatusLegend, TrendChart, formatSeconds } from '../components/Charts'
import { LoadingState } from '../components/ui/LoadingState'
import { ErrorBanner, PageHeader } from '../components/ui/PageHeader'
import { ApiError, getOverviewStats, type OverviewStats } from '../lib/api'

function Counts({ title, data, empty }: { title: string; data: Record<string, number>; empty: string }) {
  const entries = Object.entries(data)
  const max = Math.max(1, ...entries.map(([, n]) => n))
  return (
    <section className="cd-card p-5" aria-label={title}>
      <h2 className="mb-3 font-semibold">{title}</h2>
      {entries.length === 0 ? <p className="text-sm text-text-secondary">{empty}</p> : (
        <ul className="space-y-2.5 text-sm">
          {entries.map(([k, n]) => (
            <li key={k}><div className="flex justify-between"><span>{k.replace(/_/g, ' ').toLowerCase()}</span><strong>{n}</strong></div><div className="mt-1 h-1.5 rounded-pill bg-accent-light"><div className="h-1.5 rounded-pill bg-secondary" style={{ width: `${(n / max) * 100}%` }} /></div></li>
          ))}
        </ul>
      )}
    </section>
  )
}

/** Database-wide statistics for ADMIN and REVIEWER. Nothing is estimated: a figure with no source says so. */
export function ReportsPage() {
  const { token, logout } = useAuth()
  const [days, setDays] = useState(30)
  const [stats, setStats] = useState<OverviewStats | null>(null)
  const [error, setError] = useState<string | null>(null)
  const load = useCallback(async () => {
    if (!token) return
    try { setError(null); setStats(await getOverviewStats(token, days)) }
    catch (e) { if (e instanceof ApiError && e.status === 401) logout(); setError(e instanceof Error ? e.message : 'Could not load the report.') }
  }, [token, days, logout])
  useEffect(() => { void load() }, [load])

  const windowTotal = stats?.uploadsPerDay.reduce((a, d) => a + d.count, 0) ?? 0
  return (
    <div>
      <PageHeader icon={BarChart3} title="Reports" subtitle="Counts calculated by the server over every cheque. Recommendation and fraud figures appear only for modules that are switched on."
        actions={<label className="flex items-center gap-2 text-sm text-text-secondary">Period<select aria-label="Report period" value={days} onChange={(e) => setDays(Number(e.target.value))} className="rounded-sm border border-border bg-surface px-3 py-2 text-text-primary"><option value={7}>7 days</option><option value={30}>30 days</option><option value={90}>90 days</option></select></label>} />
      {error ? <ErrorBanner message={error} onRetry={() => void load()} /> : !stats ? <LoadingState label="Loading report…" /> : (
        <div className="space-y-5">
          <div className="grid grid-cols-1 gap-5 sm:grid-cols-3">
            <div className="cd-card p-5"><p className="text-sm text-text-secondary">All cheques</p><p className="text-3xl font-bold">{stats.totalCheques}</p></div>
            <div className="cd-card p-5"><p className="text-sm text-text-secondary">Uploaded in the last {days} days</p><p className="text-3xl font-bold">{windowTotal}</p></div>
            <div className="cd-card p-5"><p className="text-sm text-text-secondary">Average OCR time</p><p className="text-3xl font-bold">{formatSeconds(stats.avgOcrSeconds)}</p>{stats.avgOcrSeconds !== null && <p className="text-xs text-text-secondary">Latest successful read of {stats.ocrDurationSamples} cheques</p>}</div>
          </div>
          <div className="grid grid-cols-1 gap-5 lg:grid-cols-3">
            <section className="cd-card p-5 lg:col-span-2"><h2 className="mb-2 font-semibold">Uploads per day <span className="text-xs font-normal text-text-secondary">· {stats.timeZone}</span></h2><TrendChart perDay={stats.uploadsPerDay} /></section>
            <section className="cd-card p-5"><h2 className="mb-3 font-semibold">Status</h2>{stats.totalCheques === 0 ? <p className="text-sm text-text-secondary">No cheques yet.</p> : <div className="flex flex-wrap items-center gap-4"><Donut byStatus={stats.byStatus} total={stats.totalCheques} /><StatusLegend byStatus={stats.byStatus} /></div>}</section>
          </div>
          <div className="grid grid-cols-1 gap-5 md:grid-cols-3">
            <Counts title="Manual review cases" data={stats.reviewCasesByStatus} empty="No review cases have been opened." />
            <Counts title="Cheques by fraud review priority (latest analysis)" data={stats.fraudChequesByPriority} empty="No completed fraud analysis (the modules ship switched off)." />
            <Counts title="Cheques by risk recommendation (latest)" data={stats.decisionChequesByRecommendation} empty="No recommendations computed (the decision engine ships switched off)." />
          </div>
        </div>
      )}
    </div>
  )
}
