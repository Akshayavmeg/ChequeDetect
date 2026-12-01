import { NavLink } from 'react-router-dom'
import { X } from 'lucide-react'
import { NAV_ITEMS } from '../../lib/navigation'
import { useAuth } from '../../auth/AuthContext'
import { Logo } from './Logo'

export function Sidebar({ open, onClose }: { open: boolean; onClose: () => void }) {
  const { user } = useAuth()
  const items = NAV_ITEMS.filter((item) => !user || item.roles.includes(user.role))

  return (
    <>
      {open && <div className="fixed inset-0 z-30 bg-black/40 lg:hidden" onClick={onClose} aria-hidden="true" />}
      <aside
        aria-label="Primary"
        className={`fixed inset-y-0 left-0 z-40 flex w-[250px] flex-none flex-col bg-gradient-to-b from-primary to-primary-deep transition-transform duration-200 lg:static lg:translate-x-0 ${open ? 'translate-x-0' : '-translate-x-full'}`}
      >
        <div className="flex items-center justify-between px-5 py-6">
          <Logo />
          <button type="button" aria-label="Close menu" onClick={onClose} className="rounded-sm p-1 text-white/70 hover:bg-white/10 lg:hidden">
            <X className="h-5 w-5" />
          </button>
        </div>
        <nav className="flex-1 space-y-1 overflow-y-auto px-3">
          {items.map((item) => (
            <NavLink
              key={item.path}
              to={item.path}
              end={item.path === '/'}
              onClick={onClose}
              className={({ isActive }) =>
                `flex items-center gap-3 rounded-sm px-3.5 py-2.5 text-sm font-medium transition-colors duration-100 ${
                  isActive ? 'bg-secondary text-white shadow-sm' : 'text-white/75 hover:bg-white/10 hover:text-white'
                }`
              }
            >
              <item.icon className="h-[18px] w-[18px]" aria-hidden="true" />
              {item.label}
            </NavLink>
          ))}
        </nav>
        <p className="px-6 py-4 text-[11px] text-white/40">© ChequeDetect</p>
      </aside>
    </>
  )
}
