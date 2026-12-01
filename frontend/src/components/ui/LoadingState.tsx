import { Loader2 } from 'lucide-react'

interface LoadingStateProps {
  label?: string
}

export function LoadingState({ label = 'Loading…' }: LoadingStateProps) {
  return (
    <div className="flex flex-col items-center justify-center gap-3 py-16 text-text-secondary">
      <Loader2 className="h-6 w-6 animate-spin text-secondary" aria-hidden="true" />
      <p className="text-sm">{label}</p>
    </div>
  )
}
