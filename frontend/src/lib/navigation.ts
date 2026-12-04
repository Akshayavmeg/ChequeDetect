import {
  LayoutDashboard,
  FileSearch,
  Upload,
  ClipboardCheck,
  ShieldAlert,
  PenLine,
  Wallet,
  BarChart3,
  History,
  Settings,
  Users,
  type LucideIcon,
} from 'lucide-react'
import type { Role } from '../auth/AuthContext'
import { ROUTE_ROLES } from './permissions'

export interface NavItem {
  label: string
  path: string
  icon: LucideIcon
  roles: readonly Role[]
}

// Role permissions per docs/architecture.md and docs/development-roadmap.md M1.
export const NAV_ITEMS: NavItem[] = [
  { label: 'Overview', path: '/', icon: LayoutDashboard, roles: ROUTE_ROLES.overview },
  { label: 'Upload Cheque', path: '/upload', icon: Upload, roles: ROUTE_ROLES.upload },
  { label: 'Cheque Processing', path: '/cheques', icon: FileSearch, roles: ROUTE_ROLES.cheques },
  { label: 'Manual Review', path: '/manual-review', icon: ClipboardCheck, roles: ROUTE_ROLES.manualReview },
  { label: 'Fraud Detection', path: '/fraud-analysis', icon: ShieldAlert, roles: ROUTE_ROLES.fraud },
  { label: 'Funds Availability', path: '/funds-availability', icon: Wallet, roles: ROUTE_ROLES.funds },
  { label: 'Signature Analysis', path: '/signature-analysis', icon: PenLine, roles: ROUTE_ROLES.signature },
  { label: 'Reports', path: '/reports', icon: BarChart3, roles: ROUTE_ROLES.reports },
  { label: 'Audit Logs', path: '/audit-logs', icon: History, roles: ROUTE_ROLES.auditLogs },
  { label: 'Users & Roles', path: '/users', icon: Users, roles: ROUTE_ROLES.users },
  { label: 'Settings', path: '/settings', icon: Settings, roles: ROUTE_ROLES.settings },
]
