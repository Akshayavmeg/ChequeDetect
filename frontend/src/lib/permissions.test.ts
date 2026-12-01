import { describe, expect, it } from 'vitest'
import { NAV_ITEMS } from './navigation'
import { canAssignReviewCases, canComputeRecommendation, canProcessCheques, canRunFraudAnalysis, canViewRecommendation, canWorkReviewCases, ROUTE_ROLES } from './permissions'

describe('role permissions', () => {
  it('only an operator processes cheques; an administrator never does', () => {
    expect(canProcessCheques('OPERATOR')).toBe(true)
    expect(canProcessCheques('ADMIN')).toBe(false)
    expect(canProcessCheques('REVIEWER')).toBe(false)
    expect(canProcessCheques(undefined)).toBe(false)
  })
  it('only a reviewer works review cases; only an administrator assigns them', () => {
    expect([canWorkReviewCases('REVIEWER'), canWorkReviewCases('ADMIN'), canWorkReviewCases('OPERATOR')]).toEqual([true, false, false])
    expect([canAssignReviewCases('ADMIN'), canAssignReviewCases('REVIEWER'), canAssignReviewCases('OPERATOR')]).toEqual([true, false, false])
  })
  it('fraud findings are run by operator and reviewer; the recommendation is reviewer-computed and not shown to operators', () => {
    expect([canRunFraudAnalysis('OPERATOR'), canRunFraudAnalysis('REVIEWER'), canRunFraudAnalysis('ADMIN')]).toEqual([true, true, false])
    expect([canViewRecommendation('ADMIN'), canViewRecommendation('REVIEWER'), canViewRecommendation('OPERATOR')]).toEqual([true, true, false])
    expect([canComputeRecommendation('REVIEWER'), canComputeRecommendation('ADMIN')]).toEqual([true, false])
  })
  it('the sidebar is built from the same table as the route guards', () => {
    const byPath = Object.fromEntries(NAV_ITEMS.map((n) => [n.path, n.roles]))
    expect(byPath['/upload']).toEqual(ROUTE_ROLES.upload)
    expect(byPath['/upload']).toEqual(['OPERATOR'])
    expect(byPath['/users']).toEqual(['ADMIN'])
  })
})
