import { describe, expect, it } from 'vitest'
import { formatDateTime } from './datetime'

describe('formatDateTime', () => {
  it('formats a valid instant with a zone abbreviation and never throws on bad input', () => {
    expect(formatDateTime('2026-12-01T10:00:00Z')).toMatch(/2026/)
    expect(formatDateTime('2026-12-01T10:00:00Z')).toMatch(/[A-Z]{2,5}|GMT/)
    expect(formatDateTime(null)).toBe('—')
    expect(formatDateTime('not a date')).toBe('—')
  })
})
