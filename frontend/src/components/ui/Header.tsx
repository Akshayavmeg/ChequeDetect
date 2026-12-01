import { useEffect, useRef, useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router-dom'
import { Bell, ChevronDown, HelpCircle, LogOut, Menu, Search } from 'lucide-react'
import { useAuth } from '../../auth/AuthContext'
import { searchCheques, type SearchHit } from '../../lib/api'
import { Badge } from './Badge'

/** One open popover at a time; closes on outside click or Escape. */
export function usePopover() {
  const [open, setOpen] = useState(false)
  const ref = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (!open) return
    const click = (e: MouseEvent) => { if (!ref.current?.contains(e.target as Node)) setOpen(false) }
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') setOpen(false) }
    document.addEventListener('mousedown', click)
    document.addEventListener('keydown', key)
    return () => { document.removeEventListener('mousedown', click); document.removeEventListener('keydown', key) }
  }, [open])
  return { open, setOpen, ref }
}

const iconBtn = 'relative rounded-full p-2 text-text-secondary transition-colors hover:bg-surface-subtle'
const pop = 'absolute right-0 top-full z-20 mt-2 rounded-md border border-border bg-surface p-4 text-xs text-text-secondary shadow-card-hover'

export function Header({ onMenu }: { onMenu: () => void }) {
  const { user, logout } = useAuth()
  const navigate = useNavigate()
  const [q, setQ] = useState('')
  const searchRef = useRef<HTMLInputElement>(null)
  const [hits, setHits] = useState<SearchHit[] | null>(null)
  const [searchErr, setSearchErr] = useState(false)
  const results = usePopover()
  const { token } = useAuth()
  const notes = usePopover(), help = usePopover(), profile = usePopover()

  useEffect(() => {
    const k = (e: KeyboardEvent) => { if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') { e.preventDefault(); searchRef.current?.focus() } }
    document.addEventListener('keydown', k)
    return () => document.removeEventListener('keydown', k)
  }, [])

  useEffect(() => {
    const term = q.trim()
    if (!token || term.length < 2) { setHits(null); return }
    let alive = true
    const t = setTimeout(() => {
      searchCheques(token, term).then((h) => { if (alive) { setHits(h); setSearchErr(false) } }).catch(() => { if (alive) setSearchErr(true) })
    }, 300)
    return () => { alive = false; clearTimeout(t) }
  }, [q, token])

  function search(e: FormEvent) {
    e.preventDefault()
    const term = q.trim()
    results.setOpen(false)
    navigate(term ? `/cheques?q=${encodeURIComponent(term)}` : '/cheques')
  }

  const name = user?.username ?? ''
  return (
    <header className="flex h-16 flex-none items-center gap-3 border-b border-border bg-surface px-4 sm:px-6">
      <button type="button" aria-label="Open menu" onClick={onMenu} className={`${iconBtn} lg:hidden`}>
        <Menu className="h-5 w-5" />
      </button>

      <form role="search" onSubmit={search} className="relative max-w-xl flex-1" ref={results.ref as unknown as React.RefObject<HTMLFormElement>}>
        <Search className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-text-secondary" aria-hidden="true" />
        <input
          ref={searchRef}
          type="search"
          aria-label="Search cheques"
          value={q}
          onChange={(e) => { setQ(e.target.value); results.setOpen(true) }}
          onFocus={() => results.setOpen(true)}
          placeholder="Search file, reference, uploader, payee or account…"
          className="w-full rounded-sm border border-border bg-surface-subtle py-2.5 pl-10 pr-16 text-sm text-text-primary placeholder:text-text-secondary focus:border-secondary focus:outline-none focus:ring-2 focus:ring-secondary/20"
        />
        <kbd className="pointer-events-none absolute right-3 top-1/2 hidden -translate-y-1/2 rounded-sm bg-border px-2 py-0.5 text-[11px] text-text-secondary sm:block">Ctrl + K</kbd>
        {results.open && q.trim().length >= 2 && (
          <div role="listbox" aria-label="Search results" className="absolute left-0 right-0 top-full z-20 mt-2 max-h-96 overflow-y-auto rounded-md border border-border bg-surface p-1.5 shadow-card-hover">
            {searchErr ? <p className="p-3 text-sm text-danger">Search is unavailable right now.</p> : hits === null ? <p className="p-3 text-sm text-text-secondary">Searching…</p> : hits.length === 0 ? <p className="p-3 text-sm text-text-secondary">No cheques match “{q.trim()}”.</p> : hits.map((h) => (
              <button key={h.cheque.chequeId} type="button" role="option" aria-selected="false" onClick={() => { results.setOpen(false); setQ(''); navigate(`/cheques/${h.cheque.chequeId}`) }} className="flex w-full items-center justify-between gap-3 rounded-sm px-3 py-2 text-left hover:bg-surface-subtle">
                <span className="min-w-0"><span className="block truncate text-sm font-medium">{h.cheque.originalFilename}</span><span className="block text-xs text-text-secondary">{h.matchedOn} · {h.cheque.chequeId.slice(0, 8)}</span></span>
                <Badge status={h.cheque.status as 'UPLOADED'} />
              </button>
            ))}
            <button type="submit" className="mt-1 w-full rounded-sm px-3 py-2 text-left text-xs font-medium text-secondary hover:bg-surface-subtle">See all results for “{q.trim()}”</button>
          </div>
        )}
      </form>

      <div className="ml-auto flex items-center gap-1 sm:gap-2">
        <div className="relative" ref={notes.ref}>
          <button type="button" aria-label="Notifications" onClick={() => notes.setOpen((v) => !v)} className={iconBtn}>
            <Bell className="h-5 w-5" />
          </button>
          {notes.open && <div className={`${pop} w-64 text-center`}>No notifications yet.</div>}
        </div>

        <div className="relative" ref={help.ref}>
          <button type="button" aria-label="Help" onClick={() => help.setOpen((v) => !v)} className={iconBtn}>
            <HelpCircle className="h-5 w-5" />
          </button>
          {help.open && (
            <div className={`${pop} w-72 space-y-1.5`}>
              <p className="font-semibold text-text-primary">Quick help</p>
              <p>Press Ctrl + K to search. Search matches file name, reference (cheque ID) and uploader. Admins and reviewers can also search a confirmed payee name or the last 4 or more digits of a confirmed account. Only confirmed values are searched, cheque numbers are not searchable, and at most 20 results are shown.</p>
              <p>Upload a cheque, review the read values, then run the checks. Results are recommendations; a person makes every decision.</p>
            </div>
          )}
        </div>

        <div className="relative ml-1 border-l border-border pl-3" ref={profile.ref}>
          <button type="button" aria-label="Profile menu" aria-expanded={profile.open} onClick={() => profile.setOpen((v) => !v)} className="flex items-center gap-2 rounded-sm p-1 hover:bg-surface-subtle">
            <span className="flex h-9 w-9 items-center justify-center rounded-full bg-secondary text-sm font-semibold text-white" aria-hidden="true">{name.charAt(0).toUpperCase() || '?'}</span>
            <span className="hidden text-left leading-tight sm:block">
              <span className="block text-sm font-medium text-text-primary">{name}</span>
              <span className="block text-xs capitalize text-text-secondary">{user?.role.toLowerCase()}</span>
            </span>
            <ChevronDown className="hidden h-4 w-4 text-text-secondary sm:block" aria-hidden="true" />
          </button>
          {profile.open && (
            <div className={`${pop} w-56 !p-2`}>
              <p className="px-3 py-2"><span className="block font-medium text-text-primary">{name}</span>{user?.role}</p>
              <button type="button" onClick={logout} className="flex w-full items-center gap-2 rounded-sm px-3 py-2 text-sm text-danger hover:bg-danger-bg">
                <LogOut className="h-4 w-4" aria-hidden="true" /> Sign out
              </button>
            </div>
          )}
        </div>
      </div>
    </header>
  )
}
