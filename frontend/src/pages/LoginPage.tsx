import { useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router-dom'
import { Eye, EyeOff, Lock, Mail, ShieldCheck } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { ApiError } from '../lib/api'
import { Button } from '../components/ui/Button'
import { Logo } from '../components/ui/Logo'

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

export function LoginPage() {
  const { login } = useAuth()
  const navigate = useNavigate()

  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [rememberMe, setRememberMe] = useState(false)
  const [showPassword, setShowPassword] = useState(false)
  const [fieldErrors, setFieldErrors] = useState<{ email?: string; password?: string }>({})
  const [formError, setFormError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const [showReset, setShowReset] = useState(false)

  function validate(): boolean {
    const errors: { email?: string; password?: string } = {}
    if (!email.trim()) errors.email = 'Email is required.'
    else if (!EMAIL_PATTERN.test(email)) errors.email = 'Enter a valid email address.'
    if (!password) errors.password = 'Password is required.'
    setFieldErrors(errors)
    return Object.keys(errors).length === 0
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault()
    setFormError(null)
    if (!validate()) return

    setSubmitting(true)
    try {
      await login(email, password, rememberMe)
      navigate('/', { replace: true })
    } catch (err) {
      setFormError(
        err instanceof ApiError
          ? err.message
          : 'Unable to reach the server. Please try again.',
      )
    } finally {
      setSubmitting(false)
    }
  }

  const inputBase =
    'w-full rounded-full border bg-white py-3 pl-11 pr-3 text-sm text-text-primary placeholder:text-text-secondary transition-colors focus:outline-none focus:ring-2 focus:ring-[#1769AA]/20'
  const borderFor = (err?: string) =>
    err ? 'border-danger' : 'border-[#E8E8E8] hover:border-secondary/50 focus:border-[#1769AA]'

  return (
    <div className="flex min-h-screen flex-col bg-surface-subtle md:flex-row">
      <aside className="flex flex-col justify-center bg-gradient-to-b from-primary to-primary-deep px-8 py-10 text-white md:w-[38%]">
        <Logo />
        <h1 className="mt-10 max-w-sm text-3xl font-semibold leading-tight">Read, check and review cheques with confidence.</h1>
        <p className="mt-4 max-w-sm text-sm text-white/70">Every result is a recommendation. A person makes each decision.</p>
      </aside>

      {/* Login panel */}
      <main className="relative flex flex-1 flex-col items-center justify-center px-6 py-12">
        <div className="w-full max-w-md">
          <h2 className="text-3xl font-medium leading-tight text-[#102D59]">
            Welcome to ChequeDetect
          </h2>
          <p className="mt-3 text-sm text-text-secondary">
            Sign in to the cheque processing system.
          </p>

          <form className="mt-10 space-y-6" onSubmit={handleSubmit} noValidate>
            {formError && (
              <div
                role="alert"
                className="rounded-sm border border-danger bg-danger-bg px-3 py-2.5 text-sm text-danger"
              >
                {formError}
              </div>
            )}

            <div>
              <label htmlFor="email" className="mb-2 block text-sm font-medium text-[#0B1F36]">
                Email
              </label>
              <div className="relative">
                <Mail className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-text-secondary" aria-hidden="true" />
                <input
                  id="email"
                  type="email"
                  autoComplete="email"
                  placeholder="you@example.com"
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  className={`${inputBase} ${borderFor(fieldErrors.email)}`}
                />
              </div>
              {fieldErrors.email && <p className="mt-1.5 text-xs text-danger">{fieldErrors.email}</p>}
            </div>

            <div>
              <div className="mb-2 flex items-center justify-between">
                <label htmlFor="password" className="text-sm font-medium text-[#0B1F36]">
                  Password
                </label>
                <button
                  type="button"
                  onClick={() => setShowReset((v) => !v)}
                  className="text-xs font-medium text-[#1769AA] transition-colors hover:text-[#102D59]"
                >
                  Forgot password?
                </button>
              </div>
              <div className="relative">
                <Lock className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-text-secondary" aria-hidden="true" />
                <input
                  id="password"
                  type={showPassword ? 'text' : 'password'}
                  autoComplete="current-password"
                  placeholder="••••••••"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  className={`${inputBase} ${borderFor(fieldErrors.password)} pr-11`}
                />
                <button
                  type="button"
                  onClick={() => setShowPassword((v) => !v)}
                  aria-label={showPassword ? 'Hide password' : 'Show password'}
                  className="absolute inset-y-0 right-0 flex items-center px-3.5 text-text-secondary transition-colors hover:text-[#0B1F36]"
                >
                  {showPassword ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                </button>
              </div>
              {fieldErrors.password && <p className="mt-1.5 text-xs text-danger">{fieldErrors.password}</p>}
              {showReset && (
                <p className="mt-2 text-xs text-text-secondary">
                  Please contact your administrator to reset your password.
                </p>
              )}
            </div>

            <label className="flex items-center gap-2 text-sm text-text-secondary">
              <input
                type="checkbox"
                checked={rememberMe}
                onChange={(e) => setRememberMe(e.target.checked)}
                className="h-4 w-4 rounded-sm border-[#E8E8E8] text-[#0B1F36] focus:ring-[#1769AA]/30"
              />
              Remember me
            </label>

            <Button
              type="submit"
              loading={submitting}
              className="w-full !py-3.5 !bg-secondary hover:!bg-secondary-hover"
            >
              Sign in
            </Button>
          </form>

          <div className="mt-10 flex items-start gap-3 border-t border-[#E8E8E8] pt-6 text-xs text-text-secondary">
            <ShieldCheck className="mt-0.5 h-5 w-5 shrink-0 text-secondary" strokeWidth={1.5} aria-hidden="true" />
            <p>
              <span className="font-medium text-[#0B1F36]">Your security is our priority.</span>{' '}
              Access is encrypted and monitored in line with enterprise banking standards.
            </p>
          </div>
        </div>
      </main>
    </div>
  )
}
