/**
 * Upload-time image quality check: low RESOLUTION and BLUR are measured separately, and only ever produce a warning (an upload is never refused
 * or changed). The check runs in the browser on a read-only decode of the chosen file; the file itself is not touched and is uploaded as it is.
 *
 * Where the numbers come from (measured on the 112 approved IDRBT evaluation scans; these are reference points, not an accuracy guarantee):
 *  - Resolution: those scans are 2365-2387 px wide and the OCR engine's median text-line box is 49 px tall, i.e. text height is about 2.05% of the
 *    width. The recogniser works best around 48 px and degrades well below ~30 px, so a long side under 1500 px (about 30 px text) is warned, and under
 *    1000 px (about 20 px text; a 692 px wide screenshot measured 17 px) is warned more strongly.
 *  - Blur: the variance of the Laplacian of the grayscale image, measured at about 1200 px (exact k x k block means). On the 112 sharp scans it ranged
 *    from 1163 to 4229. The warning is set at 40% of the lowest sharp scan (465), so none of the 112 would be warned.
 * Known limit: a plain, pale or low-contrast scan can score low without being blurry. That is why the message only advises, and why the measured
 * value is shown.
 */

export const QUALITY = {
  /** Warn below this long side (px). */
  RECOMMENDED_LONG_SIDE_PX: 1500,
  /** Warn more strongly below this long side (px). */
  VERY_LOW_LONG_SIDE_PX: 1000,
  /** Sharpness is measured at about this long side (px): larger images are block-averaged down by an integer factor, never up. */
  ANALYSIS_LONG_SIDE_PX: 1200,
  /** Warn below this sharpness (Laplacian variance at ~1200 px). */
  BLUR_WARN_BELOW: 465,
  /** Text height as a fraction of the page width on the reference scans (49 px / 2387 px). */
  TEXT_HEIGHT_RATIO: 49 / 2387,
} as const

/** RGBA pixels as produced by a canvas (getImageData). */
export interface RgbaImage { width: number; height: number; data: Uint8ClampedArray }

export type ResolutionLevel = 'OK' | 'LOW' | 'VERY_LOW'
export type BlurLevel = 'OK' | 'BLURRY' | 'UNKNOWN'

export interface ImageQuality {
  width: number
  height: number
  resolution: { level: ResolutionLevel; longSidePx: number; estimatedTextHeightPx: number }
  blur: { level: BlurLevel; sharpness: number | null }
}

/** Variance of the 4-neighbour Laplacian of the grayscale image ((299R+587G+114B)/1000), after exact block-mean downsampling to about 1200 px. */
export function sharpness(img: RgbaImage): number | null {
  const { width: w, height: h, data } = img
  const k = Math.max(1, Math.ceil(Math.max(w, h) / QUALITY.ANALYSIS_LONG_SIDE_PX))
  const w2 = Math.floor(w / k), h2 = Math.floor(h / k)
  if (w2 < 3 || h2 < 3 || data.length < w * h * 4) return null
  const g = new Float64Array(w2 * h2)
  const area = k * k
  for (let y = 0; y < h2; y++) {
    for (let x = 0; x < w2; x++) {
      let sum = 0
      for (let dy = 0; dy < k; dy++) {
        let i = ((y * k + dy) * w + x * k) * 4
        for (let dx = 0; dx < k; dx++, i += 4) sum += (299 * data[i] + 587 * data[i + 1] + 114 * data[i + 2]) / 1000
      }
      g[y * w2 + x] = sum / area
    }
  }
  let n = 0, mean = 0, m2 = 0 // Welford: stable variance
  for (let y = 1; y < h2 - 1; y++) {
    for (let x = 1; x < w2 - 1; x++) {
      const c = y * w2 + x
      const lap = g[c - w2] + g[c + w2] + g[c - 1] + g[c + 1] - 4 * g[c]
      n++
      const d = lap - mean
      mean += d / n
      m2 += d * (lap - mean)
    }
  }
  return n > 0 ? m2 / n : null
}

export function assessQuality(img: RgbaImage): ImageQuality {
  const longSide = Math.max(img.width, img.height)
  const level: ResolutionLevel = longSide < QUALITY.VERY_LOW_LONG_SIDE_PX ? 'VERY_LOW' : longSide < QUALITY.RECOMMENDED_LONG_SIDE_PX ? 'LOW' : 'OK'
  const s = sharpness(img)
  return {
    width: img.width,
    height: img.height,
    resolution: { level, longSidePx: longSide, estimatedTextHeightPx: Math.round(longSide * QUALITY.TEXT_HEIGHT_RATIO) },
    blur: { level: s == null ? 'UNKNOWN' : s < QUALITY.BLUR_WARN_BELOW ? 'BLURRY' : 'OK', sharpness: s == null ? null : Math.round(s) },
  }
}

export type ImageDecoder = (file: File) => Promise<RgbaImage>

/** Read-only decode in the browser. The File is only read; nothing is written back and nothing is uploaded. */
export const decodeInBrowser: ImageDecoder = async (file) => {
  if (typeof createImageBitmap !== 'function') throw new Error('no decoder')
  const bmp = await createImageBitmap(file)
  try {
    const canvas = document.createElement('canvas')
    canvas.width = bmp.width
    canvas.height = bmp.height
    const ctx = canvas.getContext('2d', { willReadFrequently: true })
    if (!ctx) throw new Error('no canvas')
    ctx.drawImage(bmp, 0, 0)
    const d = ctx.getImageData(0, 0, bmp.width, bmp.height)
    return { width: d.width, height: d.height, data: d.data }
  } finally {
    bmp.close()
  }
}

/** Quality of a chosen file, or null when it cannot be assessed (a PDF, an undecodable file, no decoder). Never throws and never changes the file. */
export async function assessFile(file: File, decode: ImageDecoder = decodeInBrowser): Promise<ImageQuality | null> {
  if (file.type === 'application/pdf' || file.name.toLowerCase().endsWith('.pdf')) return null
  try {
    return assessQuality(await decode(file))
  } catch {
    return null
  }
}

/** Plain-language warnings, one per problem, empty when the image looks fine. Resolution and blur are reported separately. */
export function qualityWarnings(q: ImageQuality): { kind: 'resolution' | 'blur'; text: string }[] {
  const out: { kind: 'resolution' | 'blur'; text: string }[] = []
  if (q.resolution.level !== 'OK') {
    out.push({
      kind: 'resolution',
      text: `Low resolution: ${q.width} × ${q.height} px. Text will be only about ${q.resolution.estimatedTextHeightPx} px tall; cheques read best at ${QUALITY.RECOMMENDED_LONG_SIDE_PX} px or wider (roughly a 200 dpi scan or better)` +
        `${q.resolution.level === 'VERY_LOW' ? '. Handwriting is unlikely to be read correctly at this size' : ''}.`,
    })
  }
  if (q.blur.level === 'BLURRY') {
    out.push({
      kind: 'blur',
      text: `The image looks blurry (sharpness ${q.blur.sharpness}; clear scans measure above ${QUALITY.BLUR_WARN_BELOW}). Blurred text is often misread. A pale or low-contrast scan can also score low.`,
    })
  }
  return out
}
