import { useEffect, useState } from 'react'
import { getFraudReferral, type ReferralStatus as Status } from '../lib/api'

const LABELS: Record<Status, string> = {
  NOT_ANALYSED: 'Not yet analysed',
  IN_PROGRESS: 'Analysis in progress',
  ANALYSED: 'Analysed',
  REFERRED_FOR_REVIEW: 'Referred for review',
}

/** The only fraud-related information an operator sees: a neutral status. No indicators, modules or reasons. Renders nothing on error. */
export function ReferralStatus({ chequeId, token }: { chequeId: string; token: string }) {
  const [status, setStatus] = useState<Status | null>(null)

  useEffect(() => {
    let alive = true
    getFraudReferral(token, chequeId)
      .then((r) => alive && setStatus(r.status))
      .catch(() => alive && setStatus(null))
    return () => {
      alive = false
    }
  }, [token, chequeId])

  if (!status) return null
  return (
    <p className="text-sm text-text-secondary" aria-label="Review referral status">
      Review status: <span className="font-medium text-text-primary">{LABELS[status]}</span>
    </p>
  )
}
