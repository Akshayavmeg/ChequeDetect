import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { AlertTriangle, ArrowRight, CheckCircle2, FileClock, ScanText, ShieldCheck, Upload } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { ChequeTable, STATUS_FILTERS } from '../components/ChequeTable'
import { Donut, StatusLegend, TrendChart, formatSeconds } from '../components/Charts'
import { ErrorBanner } from '../components/ui/PageHeader'
import { EmptyState } from '../components/ui/EmptyState'
import { LoadingState } from '../components/ui/LoadingState'
import { ApiError, checkBackendHealth, getDualOcrStatus, getEnhanceStatus, getFieldDetectionStatus, getOverviewStats, listCheques, type ChequePage, type OverviewStats } from '../lib/api'

type Health = 'Online' | 'Enabled' | 'Disabled' | 'Unknown' | 'Unreachable'

function greeting(d = new Date()) {
  const h = d.getHours()
  return h < 12 ? 'Good Morning' : h < 18 ? 'Good Afternoon' : 'Good Evening'
}

function Kpi({ label, value, icon: Icon, tone, hint }: { label: string; value: number | string; icon: typeof Upload; tone: string; hint: string }) {
  return (
    <div className={`cd-card flex items-start gap-4 p-5 ${tone}`}>
      <span className="flex h-11 w-11 flex-none items-center justify-center rounded-sm bg-white/70"><Icon className="h-5 w-5" aria-hidden="true" /></span>
      <div>
        <p className="text-sm text-text-secondary">{label}</p>
        <p className="mt-0.5 text-3xl font-bold text-text-primary">{value}</p>
        <p className="mt-1 text-xs text-text-secondary">{hint}</p>
      </div>
    </div>
  )
}

const tone = (v: Health) => (v === 'Online' || v === 'Enabled' ? 'text-success' : v === 'Unreachable' ? 'text-danger' : 'text-text-secondary')

/** Every figure except the Recent Cheques rows comes from the backend's database-wide aggregate (GET /stats/overview), so the totals are complete, not a sample. */
export function OverviewPage() {
  const { token, user, logout } = useAuth()
  const [stats, setStats] = useState<OverviewStats | null>(null)
  const [recent, setRecent] = useState<ChequePage | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [days, setDays] = useState(7)
  const [filter, setFilter] = useState<string>('ALL')
  const [health, setHealth] = useState<Record<string, Health>>({ 'Backend API': 'Unknown', 'Field detection': 'Unknown', 'Dual OCR': 'Unknown', 'OCR enhancement': 'Unknown' })

  const load = useCallback(async () => {
    if (!token) return
    try {
      setError(null)
      const [s, r] = await Promise.all([getOverviewStats(token, days), listCheques(token, 0, 100)])
      setStats(s); setRecent(r)
    } catch (e) { if (e instanceof ApiError && e.status === 401) logout(); setError(e instanceof Error ? e.message : 'Could not load the overview.') }
  }, [token, days, logout])
  useEffect(() => {
    void load()
    const refresh = () => { if (document.visibilityState === 'visible') void load() } // pick up changes made elsewhere without a manual reload
    document.addEventListener('visibilitychange', refresh)
    window.addEventListener('focus', refresh)
    return () => { document.removeEventListener('visibilitychange', refresh); window.removeEventListener('focus', refresh) }
  }, [load])

  useEffect(() => {
    if (!token) return
    const set = (k: string, v: Health) => setHealth((h) => ({ ...h, [k]: v }))
    const flag = (k: string, p: Promise<{ enabled: boolean }>) => p.then((r) => set(k, r.enabled ? 'Enabled' : 'Disabled')).catch(() => set(k, 'Unknown'))
    checkBackendHealth().then(() => set('Backend API', 'Online')).catch(() => set('Backend API', 'Unreachable'))
    void flag('Field detection', getFieldDetectionStatus(token))
    void flag('Dual OCR', getDualOcrStatus(token))
    void flag('OCR enhancement', getEnhanceStatus(token))
  }, [token])

  const by = stats?.byStatus ?? {}
  const rows = recent?.content ?? []
  const shown = filter === 'ALL' ? rows : rows.filter((r) => r.status === filter)
  const name = (user?.username ?? '').split(/[.@]/)[0]
  const done = (by.OCR_COMPLETED ?? 0) + (by.OCR_FAILED ?? 0)
  const rate = done ? (by.OCR_COMPLETED ?? 0) / done : null
  const anyFraudModule = stats ? Object.entries(stats.modulesEnabled).some(([k, v]) => k !== 'DECISION' && v) : false
  const openCases = stats ? (stats.reviewCasesByStatus.PENDING ?? 0) + (stats.reviewCasesByStatus.IN_REVIEW ?? 0) : 0

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-[26px] font-bold text-text-primary">{greeting()}, {name.charAt(0).toUpperCase() + name.slice(1)} 👋</h1>
          <p className="mt-1 text-sm text-text-secondary">Here's your cheque processing overview.</p>
        </div>
        <label className="flex items-center gap-2 text-sm text-text-secondary">
          Trend window
          <select aria-label="Trend window" value={days} onChange={(e) => setDays(Number(e.target.value))} className="rounded-sm border border-border bg-surface px-3 py-2 text-sm text-text-primary">
            <option value={7}>Last 7 days</option><option value={14}>Last 14 days</option><option value={30}>Last 30 days</option>
          </select>
        </label>
      </div>

      {error && <ErrorBanner message={error} onRetry={() => void load()} />}

      <div className="grid grid-cols-1 gap-5 sm:grid-cols-2 xl:grid-cols-4">
        <Kpi label="Pending Review" value={stats ? openCases : '—'} icon={FileClock} tone="bg-gradient-to-br from-[#E8F0FC] to-white" hint="Open manual-review cases" />
        <Kpi label="Cheques Uploaded" value={stats?.totalCheques ?? '—'} icon={Upload} tone="bg-gradient-to-br from-[#EEEBFB] to-white" hint="All cheques, all time" />
        <Kpi label="OCR Completed" value={stats ? by.OCR_COMPLETED ?? 0 : '—'} icon={ScanText} tone="bg-gradient-to-br from-success-bg to-white" hint="Reading finished" />
        <Kpi label="Needs Attention" value={stats ? by.OCR_FAILED ?? 0 : '—'} icon={AlertTriangle} tone="bg-gradient-to-br from-danger-bg to-white" hint="Reading failed: retry from the cheque" />
      </div>

      <div className="grid grid-cols-1 gap-5 lg:grid-cols-3">
        <section className="cd-card p-5 lg:col-span-2" aria-label="Processing trend">
          <h2 className="mb-2 font-semibold">Processing Trend <span className="text-xs font-normal text-text-secondary">· cheques uploaded per day{stats ? ` (${stats.timeZone})` : ''}</span></h2>
          {stats ? <TrendChart perDay={stats.uploadsPerDay} /> : <LoadingState />}
        </section>
        <section className="cd-card p-5" aria-label="Cheque status distribution">
          <h2 className="mb-3 font-semibold">Cheque Status Distribution</h2>
          {!stats ? <LoadingState /> : stats.totalCheques === 0 ? <p className="py-10 text-center text-sm text-text-secondary">No cheques yet.</p> : (
            <div className="flex flex-wrap items-center gap-4"><Donut byStatus={by} total={stats.totalCheques} /><StatusLegend byStatus={by} /></div>
          )}
        </section>
      </div>

      <div className="grid grid-cols-1 gap-5 lg:grid-cols-3">
        <section className="cd-card p-5 lg:col-span-2" aria-label="Recent cheques">
          <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
            <h2 className="text-lg font-semibold">Recent Cheques</h2>
            <div className="flex flex-wrap items-center gap-1 rounded-sm bg-surface-subtle p-1" role="group" aria-label="Status filter">
              {STATUS_FILTERS.map((f) => (
                <button key={f.id} type="button" aria-pressed={filter === f.id} onClick={() => setFilter(f.id)} className={`rounded-sm px-3 py-1.5 text-xs font-medium ${filter === f.id ? 'bg-secondary text-white' : 'text-text-secondary hover:bg-border'}`}>{f.label}</button>
              ))}
            </div>
            <Link to="/cheques" className="flex items-center gap-1 text-sm font-medium text-secondary hover:underline">View All <ArrowRight className="h-4 w-4" aria-hidden="true" /></Link>
          </div>
          {!recent && !error ? <LoadingState label="Loading cheques…" /> : shown.length === 0 ? <EmptyState title="No cheques to show" description={filter === 'ALL' ? 'Uploaded cheques will appear here.' : 'None of the newest cheques have this status.'} /> : <ChequeTable rows={shown.slice(0, 5)} />}
          <p className="mt-3 text-xs text-text-secondary">The table shows the 100 newest cheques at most; the cards and charts above count every cheque.</p>
        </section>

        <div className="space-y-5">
          <section className="cd-card bg-gradient-to-br from-primary to-[#17407F] p-5 text-white" aria-label="Fraud monitoring">
            <h2 className="flex items-center gap-2 font-semibold"><ShieldCheck className="h-5 w-5" aria-hidden="true" /> Fraud Monitoring</h2>
            {!stats ? <p className="mt-3 text-sm text-white/70">Loading…</p> : !anyFraudModule ? (
              <p className="mt-3 text-sm text-white/80">No fraud or anomaly module is switched on, so there are no alerts to count. This is not the same as "no fraud found".</p>
            ) : (
              <p className="mt-3 text-sm text-white/80">Cheques whose latest analysis is at elevated priority: {stats.fraudChequesByPriority.ELEVATED ?? 0} · high priority: {stats.fraudChequesByPriority.HIGH ?? 0}. This is a count of cheques, not of analyses run ({stats.fraudRunsTotal}), and a priority is a prompt to look, not a finding of fraud.</p>
            )}
            {<Link to="/fraud-analysis" className="mt-3 inline-flex items-center gap-1 text-sm font-medium text-white underline">Open Fraud Analysis <ArrowRight className="h-4 w-4" aria-hidden="true" /></Link>}
          </section>

          <section className="cd-card p-5" aria-label="Processing performance">
            <h2 className="font-semibold">Processing Performance</h2>
            <p className="mt-2 text-3xl font-bold">{rate === null ? '—' : `${(rate * 100).toFixed(1)}%`}</p>
            <p className="text-xs text-text-secondary">OCR completion: finished reads that succeeded</p>
            <div className="mt-3 h-2 rounded-pill bg-accent-light"><div className="h-2 rounded-pill bg-secondary" style={{ width: `${(rate ?? 0) * 100}%` }} /></div>
            <p className="mt-3 text-sm">Average OCR time: <strong>{stats ? formatSeconds(stats.avgOcrSeconds) : '…'}</strong></p>
            {stats && stats.avgOcrSeconds !== null && <p className="text-xs text-text-secondary">Latest successful read of each cheque ({stats.ocrDurationSamples} cheques, newest 1000 at most).</p>}
          </section>

          <section className="cd-card p-5" aria-label="System health">
            <h2 className="mb-3 font-semibold">System Health</h2>
            <ul className="space-y-2 text-sm">
              {Object.entries(health).map(([k, v]) => (
                <li key={k} className="flex items-center justify-between"><span className="flex items-center gap-2"><CheckCircle2 className={`h-4 w-4 ${tone(v)}`} aria-hidden="true" />{k}</span><span className={tone(v)}>{v}</span></li>
              ))}
            </ul>
          </section>
        </div>
      </div>
    </div>
  )
}
