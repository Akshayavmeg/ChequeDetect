/** ChequeDetect wordmark: a cheque outlined with a tick (Lucide-style stroke icon) plus the name. */
export function LogoMark({ className = 'h-7 w-7' }: { className?: string }) {
  return (
    <svg viewBox="0 0 32 32" className={className} fill="none" aria-hidden="true">
      <rect x="3" y="7" width="26" height="18" rx="3.5" stroke="currentColor" strokeWidth="2" />
      <path d="M8 12h7M8 16h4" stroke="currentColor" strokeWidth="2" strokeLinecap="round" opacity=".6" />
      <path d="M15 20.5l3.2 3 6.3-7.5" stroke="#4C8DFF" strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  )
}

export function Logo({ onDark = true, subtitle = true }: { onDark?: boolean; subtitle?: boolean }) {
  return (
    <div className={`flex items-center gap-2.5 ${onDark ? 'text-white' : 'text-primary'}`}>
      <LogoMark className="h-8 w-8" />
      <div className="leading-tight">
        <span className="block text-[19px] font-semibold tracking-tight">
          Cheque<span className="text-[#4C8DFF]">Detect</span>
        </span>
        {subtitle && <span className={`block text-[11px] ${onDark ? 'text-white/60' : 'text-text-secondary'}`}>Cheque Processing System</span>}
      </div>
    </div>
  )
}
