import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { login as loginRequest } from '../lib/api'

export type Role = 'ADMIN' | 'OPERATOR' | 'REVIEWER'

export interface AuthUser {
  username: string
  role: Role
}

interface StoredSession extends AuthUser {
  accessToken: string
}

interface AuthContextValue {
  user: AuthUser | null
  token: string | null
  isAuthenticated: boolean
  login: (email: string, password: string, rememberMe: boolean) => Promise<void>
  logout: () => void
}

const STORAGE_KEY = 'massmutual.session'
const AuthContext = createContext<AuthContextValue | undefined>(undefined)

function readStoredSession(): StoredSession | null {
  const raw = localStorage.getItem(STORAGE_KEY) ?? sessionStorage.getItem(STORAGE_KEY)
  if (!raw) return null
  try {
    return JSON.parse(raw) as StoredSession
  } catch {
    return null
  }
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<StoredSession | null>(() => readStoredSession())

  useEffect(() => {
    // Keep the two storage locations in sync with current session state.
  }, [session])

  const value = useMemo<AuthContextValue>(
    () => ({
      user: session ? { username: session.username, role: session.role } : null,
      token: session?.accessToken ?? null,
      isAuthenticated: session !== null,
      login: async (email, password, rememberMe) => {
        const result = await loginRequest(email, password)
        const next: StoredSession = {
          username: result.username,
          role: result.role,
          accessToken: result.accessToken,
        }
        const store = rememberMe ? localStorage : sessionStorage
        store.setItem(STORAGE_KEY, JSON.stringify(next))
        setSession(next)
      },
      logout: () => {
        localStorage.removeItem(STORAGE_KEY)
        sessionStorage.removeItem(STORAGE_KEY)
        setSession(null)
      },
    }),
    [session],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext)
  if (!ctx) throw new Error('useAuth must be used within AuthProvider')
  return ctx
}
