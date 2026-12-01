import type { LucideIcon } from 'lucide-react'
import type { ReactNode } from 'react'
import { AlertCircle } from 'lucide-react'

export function PageHeader({ title, subtitle, icon: Icon, actions }: { title: string; subtitle?: string; icon?: LucideIcon; actions?: ReactNode }) {
  return (
    <div className="mb-6 flex flex-wrap items-start justify-between gap-3">
      <div className="flex items-start gap-3">
        {Icon && <span className="mt-0.5 flex h-10 w-10 flex-none items-center justify-center rounded-sm bg-accent-light text-secondary"><Icon className="h-5 w-5" aria-hidden="true" /></span>}
        <div>
          <h1 className="text-[26px] font-bold leading-tight text-text-primary">{title}</h1>
          {subtitle && <p className="mt-1 max-w-3xl text-sm text-text-secondary">{subtitle}</p>}
        </div>
      </div>
      {actions}
    </div>
  )
}

export function ErrorBanner({ message, onRetry }: { message: string; onRetry?: () => void }) {
  return (
    <div role="alert" className="flex items-center justify-between gap-3 rounded-md bg-danger-bg px-4 py-3 text-sm text-danger">
      <span className="flex items-center gap-2"><AlertCircle className="h-4 w-4 flex-none" aria-hidden="true" />{message}</span>
      {onRetry && <button type="button" className="font-semibold underline" onClick={onRetry}>Retry</button>}
    </div>
  )
}
