import { Navigate, Outlet } from 'react-router-dom'
import { useAuth, type Role } from './AuthContext'

interface ProtectedRouteProps {
  allowedRoles?: readonly Role[]
}

export function ProtectedRoute({ allowedRoles }: ProtectedRouteProps) {
  const { isAuthenticated, user } = useAuth()

  if (!isAuthenticated || !user) {
    return <Navigate to="/login" replace />
  }

  if (allowedRoles && !allowedRoles.includes(user.role)) {
    return <Navigate to="/" replace />
  }

  return <Outlet />
}
