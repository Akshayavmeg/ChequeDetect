import { useCallback, useEffect, useState } from 'react'
import { Settings } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { LoadingState } from '../components/ui/LoadingState'
import { ErrorBanner, PageHeader } from '../components/ui/PageHeader'
import { ApiError, getSettings, type Setting } from '../lib/api'

/** ADMIN only, read-only. Shows the running configuration from an allow-list (no secrets). Flags and policies are changed through deployment configuration with approval, not from this screen. */
export function SettingsPage() {
  const { token, logout } = useAuth()
  const [items, setItems] = useState<Setting[] | null>(null)
  const [error, setError] = useState<string | null>(null)
  const load = useCallback(async () => {
    if (!token) return
    try { setError(null); setItems(await getSettings(token)) }
    catch (e) { if (e instanceof ApiError && e.status === 401) logout(); setError(e instanceof Error ? e.message : 'Could not load the settings.') }
  }, [token, logout])
  useEffect(() => { void load() }, [load])
  const groups = [...new Set(items?.map((i) => i.group))]
  return (
    <div>
      <PageHeader icon={Settings} title="Settings" subtitle="The configuration the application is running with. This view is read-only: changing a flag or policy needs an approved deployment change." />
      {error ? <ErrorBanner message={error} onRetry={() => void load()} /> : !items ? <LoadingState label="Loading settings…" /> : (
        <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
          {groups.map((g) => (
            <section key={g} className="cd-card p-5" aria-label={g}>
              <h2 className="mb-3 font-semibold">{g}</h2>
              <dl className="divide-y divide-border text-sm">
                {items.filter((i) => i.group === g).map((i) => (
                  <div key={i.key} className="flex items-center justify-between gap-3 py-2"><dt className="break-all font-mono text-xs text-text-secondary">{i.key.replace('app.', '')}</dt>
                    <dd className={`flex-none rounded-pill px-2.5 py-0.5 text-xs font-medium ${i.value === 'true' ? 'bg-success-bg text-success' : i.value === 'false' ? 'bg-surface-subtle text-text-secondary' : 'bg-accent-light text-secondary'}`}>{i.value === 'true' ? 'On' : i.value === 'false' ? 'Off' : i.value}</dd></div>
                ))}
              </dl>
            </section>
          ))}
        </div>
      )}
    </div>
  )
}
