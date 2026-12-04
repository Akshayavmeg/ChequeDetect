import type { Role } from '../auth/AuthContext'

/**
 * Single source of truth for who may open what. The sidebar (lib/navigation.ts), the route guards (App.tsx) and every action button read from here, so the three can never disagree.
 * The backend enforces the same rules with @PreAuthorize (403 for anyone else): this file only decides what to SHOW. See AccessControlIntegrationTest for the server side.
 *
 *  ADMIN    administers: dashboard, reports, users, settings, audit logs, monitors cheques and review cases, assigns cases. Never uploads, reads, confirms or works a case.
 *  OPERATOR processes: upload, OCR, confirm/correct fields, validation, fraud/anomaly findings, refers a cheque for review.
 *  REVIEWER reviews: review queue, claim/release, evidence, notes, disputes, outcomes.
 */
export const ALL_ROLES: Role[] = ['ADMIN', 'OPERATOR', 'REVIEWER']

export const ROUTE_ROLES = {
  overview: ALL_ROLES,
  upload: ['OPERATOR'],
  cheques: ALL_ROLES,
  manualReview: ['ADMIN', 'REVIEWER'],
  fraud: ALL_ROLES,
  signature: ALL_ROLES,
  funds: ALL_ROLES,
  reports: ['ADMIN'],
  auditLogs: ['ADMIN'],
  users: ['ADMIN'],
  settings: ['ADMIN'],
} as const satisfies Record<string, readonly Role[]>

type R = Role | undefined | null
/** Operator-only processing actions: upload, start OCR, confirm/correct, validation, field detection, refer for review. */
export const canProcessCheques = (r: R) => r === 'OPERATOR'
/** Run a fraud/anomaly analysis (everyone allowed to open the page can view the findings). */
export const canRunFraudAnalysis = (r: R) => r === 'OPERATOR' || r === 'REVIEWER'
/** Compute or view the risk recommendation (a reviewer's evidence; an administrator may view it). */
export const canViewRecommendation = (r: R) => r === 'ADMIN' || r === 'REVIEWER'
export const canComputeRecommendation = (r: R) => r === 'REVIEWER'
/** Claim, release, note, dispute and record an outcome on a review case. */
export const canWorkReviewCases = (r: R) => r === 'REVIEWER'
/** Assign a case to a reviewer. */
export const canAssignReviewCases = (r: R) => r === 'ADMIN'
