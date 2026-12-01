import { useCallback, useEffect, useState } from 'react'
import { Check, Users } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { LoadingState } from '../components/ui/LoadingState'
import { ErrorBanner, PageHeader } from '../components/ui/PageHeader'
import { ApiError, listUsers, type UserRow } from '../lib/api'
import { formatDateTime } from '../lib/datetime'
import { NAV_ITEMS } from '../lib/navigation'

const ROLES = ['ADMIN', 'REVIEWER', 'OPERATOR'] as const

/** ADMIN only. Lists accounts and what each role can open. Creating users, changing roles and deactivating accounts are not offered: no such backend exists and each needs an approved process. */
export function UsersPage() {
  const { token, logout } = useAuth()
  const [users, setUsers] = useState<UserRow[] | null>(null)
  const [error, setError] = useState<string | null>(null)
  const load = useCallback(async () => {
    if (!token) return
    try { setError(null); setUsers(await listUsers(token)) }
    catch (e) { if (e instanceof ApiError && e.status === 401) logout(); setError(e instanceof Error ? e.message : 'Could not load the users.') }
  }, [token, logout])
  useEffect(() => { void load() }, [load])
  return (
    <div className="space-y-5">
      <PageHeader icon={Users} title="Users & Roles" subtitle="Accounts and the pages each role can open. Account creation, role changes and deactivation are not available yet." />
      <section className="cd-card p-5">
        <h2 className="mb-3 font-semibold">Accounts</h2>
        {error ? <ErrorBanner message={error} onRetry={() => void load()} /> : !users ? <LoadingState label="Loading users…" /> : (
          <div className="overflow-x-auto"><table className="w-full min-w-[560px] text-sm">
            <thead><tr className="border-b border-border bg-surface-subtle text-left text-xs font-semibold uppercase tracking-wide text-text-secondary"><th className="px-4 py-3">Username</th><th className="px-4 py-3">Email</th><th className="px-4 py-3">Role</th><th className="px-4 py-3">Status</th><th className="px-4 py-3">Created</th></tr></thead>
            <tbody>{users.map((u) => (
              <tr key={u.id} className="border-b border-border last:border-0"><td className="px-4 py-3 font-medium">{u.username}</td><td className="px-4 py-3">{u.email}</td><td className="px-4 py-3">{u.role}</td>
                <td className="px-4 py-3"><span className={`rounded-pill px-2.5 py-1 text-xs font-medium ${u.active ? 'bg-success-bg text-success' : 'bg-danger-bg text-danger'}`}>{u.active ? 'Active' : 'Inactive'}</span></td>
                <td className="px-4 py-3 text-text-secondary">{formatDateTime(u.createdAt)}</td></tr>))}</tbody>
          </table></div>
        )}
      </section>
      <section className="cd-card p-5" aria-label="Role responsibilities">
        <h2 className="mb-3 font-semibold">What each role does</h2>
        <dl className="grid grid-cols-1 gap-4 text-sm md:grid-cols-3">
          <div><dt className="font-semibold text-primary">Administrator</dt><dd className="mt-1 text-text-secondary">Runs the system: dashboard, reports, users, settings, audit logs, monitoring of cheques and review cases, assigning cases. Does not upload or process cheques and does not work review cases.</dd></div>
          <div><dt className="font-semibold text-primary">Operator</dt><dd className="mt-1 text-text-secondary">Processes cheques: upload, read (OCR), confirm and correct fields, validation, fraud and anomaly findings, and refers a cheque for manual review.</dd></div>
          <div><dt className="font-semibold text-primary">Reviewer</dt><dd className="mt-1 text-text-secondary">Reviews: the review queue, claim and release, evidence, notes, disputes and the recorded outcome. Recommendation only: nothing is approved, rejected or paid.</dd></div>
        </dl>
      </section>
      <section className="cd-card p-5">
        <h2 className="mb-3 font-semibold">Page access by role</h2>
        <div className="overflow-x-auto"><table className="w-full min-w-[420px] text-sm">
          <thead><tr className="border-b border-border bg-surface-subtle text-left text-xs font-semibold uppercase tracking-wide text-text-secondary"><th className="px-4 py-3">Page</th>{ROLES.map((r) => <th key={r} className="px-4 py-3 text-center">{r}</th>)}</tr></thead>
          <tbody>{NAV_ITEMS.map((n) => (
            <tr key={n.path} className="border-b border-border last:border-0"><td className="px-4 py-3">{n.label}</td>
              {ROLES.map((r) => <td key={r} className="px-4 py-3 text-center">{n.roles.includes(r) ? <Check className="mx-auto h-4 w-4 text-success" aria-label="Allowed" /> : <span className="text-text-secondary" aria-label="Not allowed">—</span>}</td>)}</tr>))}</tbody>
        </table></div>
      </section>
    </div>
  )
}
