import { describe, expect, it } from 'vitest'
import { QUALITY, assessFile, assessQuality, qualityWarnings, sharpness, type RgbaImage } from './imageQuality'

// Generic numeric arrays only. No cheque image, no real data.
function rgba(w: number, h: number, f: (x: number, y: number, c: number) => number): RgbaImage {
  const data = new Uint8ClampedArray(w * h * 4)
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const i = (y * w + x) * 4
    data[i] = f(x, y, 0); data[i + 1] = f(x, y, 1); data[i + 2] = f(x, y, 2); data[i + 3] = 255
  }
  return { width: w, height: h, data }
}
/** The same deterministic pattern the Python reference was run on (see the golden numbers below). */
const pattern = (x: number, y: number, c: number) => (x * 7 + y * 13 + c * 29 + ((x * y) % 17) * 5) % 256
/** Fine vertical stripes: a stand-in for crisp text strokes. */
const stripes = (period: number) => (x: number) => (Math.floor(x / period) % 2 === 0 ? 20 : 235)
/** A horizontal box blur of the same stripes: the same content with its edges smeared. */
function blurredStripes(w: number, h: number, period: number, radius: number): RgbaImage {
  const row = Array.from({ length: w }, (_, x) => stripes(period)(x))
  const sm = row.map((_, x) => { let s = 0, n = 0; for (let d = -radius; d <= radius; d++) { const j = x + d; if (j >= 0 && j < w) { s += row[j]; n++ } } return s / n })
  return rgba(w, h, (x) => sm[x])
}

describe('sharpness: the same arithmetic as the Python reference', () => {
  it('matches the reference numbers exactly (no downsampling, and with block-mean downsampling)', () => {
    expect(sharpness(rgba(64, 48, pattern))).toBeCloseTo(33741.951950419534, 6)
    expect(sharpness(rgba(1300, 40, pattern))).toBeCloseTo(8731.998362734796, 6)     // k = 2
    expect(sharpness(rgba(1201, 30, pattern))).toBeCloseTo(8123.180473106806, 6)     // k = 2 (just over 1200)
    expect(sharpness(rgba(2400, 60, pattern))).toBeCloseTo(8448.530737989126, 6)     // k = 2
  })
  it('is zero for a flat image and null for an image too small to measure', () => {
    expect(sharpness(rgba(300, 200, () => 128))).toBe(0)
    expect(sharpness(rgba(2, 2, () => 0))).toBeNull()
    expect(sharpness({ width: 100, height: 100, data: new Uint8ClampedArray(10) })).toBeNull()
  })
  it('falls clearly when the same content is smeared', () => {
    const crisp = sharpness(rgba(600, 40, (x) => stripes(3)(x)))!
    const soft = sharpness(blurredStripes(600, 40, 3, 6))!
    expect(crisp).toBeGreaterThan(QUALITY.BLUR_WARN_BELOW * 5)
    expect(soft).toBeLessThan(crisp / 10)
    expect(soft).toBeLessThan(QUALITY.BLUR_WARN_BELOW)
  })
})

describe('assessQuality: resolution and blur are separate', () => {
  const crisp = (w: number, h: number) => rgba(w, h, (x) => stripes(3)(x))
  it('classifies resolution at the exact boundaries of the long side', () => {
    const level = (w: number, h: number) => assessQuality(crisp(w, h)).resolution.level
    expect(level(1000, 100)).toBe('LOW')
    expect(level(999, 100)).toBe('VERY_LOW')
    expect(level(1499, 100)).toBe('LOW')
    expect(level(1500, 100)).toBe('OK')
    expect(level(100, 1500)).toBe('OK')            // uses the longer side
    expect(assessQuality(crisp(692, 388)).resolution).toMatchObject({ level: 'VERY_LOW', longSidePx: 692, estimatedTextHeightPx: 14 })
    expect(assessQuality(crisp(2387, 100)).resolution.estimatedTextHeightPx).toBe(49)    // the reference scans
  })
  it('judges blur independently of resolution', () => {
    const lowResSharp = assessQuality(crisp(700, 60))
    expect(lowResSharp.resolution.level).toBe('VERY_LOW')
    expect(lowResSharp.blur.level).toBe('OK')                              // small but crisp: only the resolution is flagged
    const bigBlurry = assessQuality(blurredStripes(1600, 60, 3, 6))
    expect(bigBlurry.resolution.level).toBe('OK')
    expect(bigBlurry.blur.level).toBe('BLURRY')                            // large but smeared: only the blur is flagged
    const both = assessQuality(blurredStripes(700, 60, 3, 6))
    expect([both.resolution.level, both.blur.level]).toEqual(['VERY_LOW', 'BLURRY'])
  })
  it('reports blur as unknown rather than guessing when the image cannot be measured', () => {
    expect(assessQuality(rgba(2, 2, () => 0)).blur).toEqual({ level: 'UNKNOWN', sharpness: null })
  })
  it('the blur threshold sits below the lowest sharp reference scan', () => {
    expect(QUALITY.BLUR_WARN_BELOW).toBeLessThan(1163)                      // the lowest of the 112 measured reference scans
    expect(QUALITY.BLUR_WARN_BELOW / 1163).toBeCloseTo(0.4, 1)
  })
})

describe('qualityWarnings', () => {
  it('says nothing for a good image', () => {
    expect(qualityWarnings(assessQuality(rgba(1600, 60, (x) => stripes(3)(x))))).toEqual([])
  })
  it('gives one separate message per problem, with the measured values and no verdict on the cheque', () => {
    const w = qualityWarnings(assessQuality(blurredStripes(700, 60, 3, 6)))
    expect(w.map((x) => x.kind)).toEqual(['resolution', 'blur'])
    expect(w[0].text).toMatch(/Low resolution: 700 × 60 px/)
    expect(w[0].text).toMatch(/Handwriting is unlikely to be read correctly/)
    expect(w[1].text).toMatch(/looks blurry \(sharpness \d+; clear scans measure above 465\)/)
    expect(w.map((x) => x.text).join(' ')).not.toMatch(/reject|invalid|fraud|forged/i)
  })
  it('uses the milder wording between 1000 and 1500 px', () => {
    const w = qualityWarnings(assessQuality(rgba(1200, 60, (x) => stripes(3)(x))))
    expect(w).toHaveLength(1)
    expect(w[0].text).not.toMatch(/unlikely/)
  })
})

describe('assessFile', () => {
  const bytesOf = (f: File) => new Promise<Uint8Array>((res, rej) => { const r = new FileReader(); r.onload = () => res(new Uint8Array(r.result as ArrayBuffer)); r.onerror = () => rej(r.error); r.readAsArrayBuffer(f) })
  const png = () => new File([new Uint8Array([1, 2, 3, 4, 5])], 'a.png', { type: 'image/png', lastModified: 1234 })
  it('measures through the supplied decoder, and leaves the file untouched', async () => {
    const f = png()
    const before = await bytesOf(f)
    const q = await assessFile(f, async () => rgba(700, 60, (x) => stripes(3)(x)))
    expect(q?.resolution.level).toBe('VERY_LOW')
    expect(await bytesOf(f)).toEqual(before)
    expect([f.name, f.size, f.type, f.lastModified]).toEqual(['a.png', 5, 'image/png', 1234])
  })
  it('does not assess PDFs (and never decodes them)', async () => {
    let called = false
    const q = await assessFile(new File(['%PDF'], 'a.pdf', { type: 'application/pdf' }), async () => { called = true; return rgba(10, 10, () => 0) })
    expect(q).toBeNull()
    expect(called).toBe(false)
  })
  it('returns null instead of throwing when the file cannot be decoded', async () => {
    expect(await assessFile(png(), async () => { throw new Error('bad image') })).toBeNull()
    expect(await assessFile(png())).toBeNull()                         // no browser decoder in this environment
  })
})
