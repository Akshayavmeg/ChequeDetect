import { describe, expect, it } from 'vitest'
import { MAX_UPLOAD_BYTES, formatBytes, validateFile } from './uploadValidation'

const file = (name: string, type: string, size = 100) => new File([new Uint8Array(size)], name, { type })

describe('validateFile', () => {
  it('accepts JPEG, PNG and PDF', () => {
    expect(validateFile(file('a.jpg', 'image/jpeg'))).toBeNull()
    expect(validateFile(file('a.png', 'image/png'))).toBeNull()
    expect(validateFile(file('a.pdf', 'application/pdf'))).toBeNull()
  })
  it('rejects other types and mismatched extensions', () => {
    expect(validateFile(file('a.txt', 'text/plain'))).toMatch(/Only JPEG, PNG and PDF/)
    expect(validateFile(file('a.exe', 'image/png'))).toMatch(/Only JPEG, PNG and PDF/)
  })
  it('rejects empty and oversized files', () => {
    expect(validateFile(file('a.png', 'image/png', 0))).toMatch(/empty/)
    expect(validateFile(file('a.png', 'image/png', MAX_UPLOAD_BYTES + 1))).toMatch(/10 MB/)
  })
  it('formats sizes', () => {
    expect(formatBytes(512)).toBe('512 B')
    expect(formatBytes(2048)).toBe('2.0 KB')
    expect(formatBytes(5 * 1024 * 1024)).toBe('5.0 MB')
  })
})
