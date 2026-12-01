import { useEffect, useState } from 'react'
import { Outlet, useLocation } from 'react-router-dom'
import { Sidebar } from '../components/ui/Sidebar'
import { Header } from '../components/ui/Header'
import { NAV_ITEMS } from '../lib/navigation'

export function DashboardLayout() {
  const { pathname } = useLocation()
  const [menuOpen, setMenuOpen] = useState(false)
  const active = NAV_ITEMS.find((i) => (i.path === '/' ? pathname === '/' : pathname.startsWith(i.path)))
  useEffect(() => { document.title = `${active?.label ?? 'Overview'} · ChequeDetect` }, [active])

  return (
    <div className="flex h-screen">
      <Sidebar open={menuOpen} onClose={() => setMenuOpen(false)} />
      <div className="flex min-w-0 flex-1 flex-col">
        <Header onMenu={() => setMenuOpen(true)} />
        <main className="flex-1 overflow-y-auto [&_.grid>*]:min-w-0 bg-surface-subtle p-4 sm:p-6 lg:p-8">
          <Outlet />
        </main>
      </div>
    </div>
  )
}
