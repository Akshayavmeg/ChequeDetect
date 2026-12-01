import type { OcrExtraction, OcrFieldKey } from './api'

/**
 * Finds WHERE an extracted field is on the page, using only the boxes the OCR engine returned.
 *
 * The OCR response gives each field's value and a list of text-line boxes, but NOT which line a field came from. So a field is located by looking
 * for its value in the text of those lines, with the same normalisation the extractor used (see ai-service/app/ocr/extract.py and rules.py). A field
 * is highlighted ONLY when exactly one line matches; if several lines match, or none, or the matching box is not valid, there is NO highlight and the
 * reason is reported. Nothing is estimated, approximated or placed by hand.
 *
 * The box is the whole text line the value was read from, so it can be wider than the value itself (an OCR line may hold more than one field).
 */

export type LocationStatus =
  | 'LOCATED' // exactly one text line holds the value, and its box is valid
  | 'AMBIGUOUS' // the value appears in more than one text line: no highlight
  | 'NO_MATCH' // no text line holds the value: no highlight
  | 'NO_VALID_BOX' // the matching line has no usable bounding box: no highlight
  | 'NOT_EXTRACTED' // the field has no value, so there is nothing to locate

export type Box = [number, number, number, number] // [x0, y0, x1, y1] in pixels of the page image the OCR engine read

export interface FieldLocation {
  field: OcrFieldKey
  status: LocationStatus
  boxes: Box[] // empty unless LOCATED (amount in words may use several lines)
  matches: number // how many text lines matched (for AMBIGUOUS)
}

export interface PageSize { width: number; height: number }

type Region = OcrExtraction['regions'][number]

const NUM_WORDS = new Set(
  'one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty thirty forty fifty sixty seventy eighty ninety hundred thousand lakh lakhs crore'.split(' '),
)

/** A usable box: four finite numbers, non-negative, with positive width and height (and inside the page when the page size is known). */
export function validBox(b: unknown, size?: PageSize | null): b is Box {
  if (!Array.isArray(b) || b.length !== 4 || !b.every((n) => typeof n === 'number' && Number.isFinite(n))) return false
  const [x0, y0, x1, y1] = b as number[]
  if (x0 < 0 || y0 < 0 || x1 <= x0 || y1 <= y0) return false
  if (size && (x1 > size.width + 1 || y1 > size.height + 1)) return false
  return true
}

const centreY = (r: Region) => (r.bbox[1] + r.bbox[3]) / 2

export function locateFields(result: OcrExtraction, size?: PageSize | null): Record<OcrFieldKey, FieldLocation> {
  const regions = result.regions.filter((r) => r.page === result.selectedPage)
  // y filters of the extractor (fractions of the page height) can only be applied when the page size is known; without it more lines may match, which
  // can only make a field ambiguous, never wrongly located.
  const yfrac = (r: Region) => (size && size.height > 0 && Array.isArray(r.bbox) && r.bbox.length === 4 ? centreY(r) / size.height : null)
  const inBand = (r: Region, test: (y: number) => boolean) => { const y = yfrac(r); return y == null || test(y) }

  const matchers: Record<OcrFieldKey, (value: string) => Region[]> = {
    // rules.select_cheque_number: digit runs of 6+ digits in the bottom band (y >= 0.80); the value is the FIRST 6 digits of a run
    chequeNumber: (v) => regions.filter((r) => inBand(r, (y) => y >= 0.8) && [...r.text.matchAll(/\d+/g)].some((m) => m[0].length >= 6 && m[0].slice(0, 6) === v)),
    // rules.strict_ifsc_candidates: strict IFSC on the upper-cased alphanumeric-only line text
    ifsc: (v) => regions.filter((r) => [...r.text.replace(/[^A-Za-z0-9]/g, '').toUpperCase().matchAll(/[A-Z]{4}0[A-Z0-9]{6}/g)].some((m) => m[0] === v)),
    // _account: spaces and hyphens removed, then runs of 9-18 digits, upper part of the page (y < 0.8)
    accountNumber: (v) => regions.filter((r) => inBand(r, (y) => y < 0.8) && [...r.text.replace(/[ -]/g, '').matchAll(/\d{9,18}/g)].some((m) => m[0] === v)),
    // _amount_numeric: "<digits>/-", "<digits>/=" or "₹<digits>", commas removed (y < 0.8)
    amountNumeric: (v) =>
      regions.filter((r) => inBand(r, (y) => y < 0.8) &&
        [...r.text.matchAll(/(?:₹\s*)?(\d[\d,]*(?:\.\d{1,2})?)\s*(?:\/-|\/=)|₹\s*(\d[\d,]*(?:\.\d{1,2})?)/g)].some((m) => (m[1] ?? m[2]).replace(/,/g, '') === v)),
    // _date: all digits of the line must form ddmmyyyy (a real date, 2000-2100), upper half of the page (y < 0.5); the value is yyyy-mm-dd
    chequeDate: (v) =>
      regions.filter((r) => {
        if (!inBand(r, (y) => y < 0.5)) return false
        const d = r.text.replace(/\D/g, '')
        if (d.length !== 8) return false
        const dd = Number(d.slice(0, 2)), mm = Number(d.slice(2, 4)), yy = Number(d.slice(4))
        const dt = new Date(Date.UTC(yy, mm - 1, dd))
        if (dt.getUTCFullYear() !== yy || dt.getUTCMonth() !== mm - 1 || dt.getUTCDate() !== dd || yy < 2000 || yy > 2100) return false
        return `${String(yy).padStart(4, '0')}-${String(mm).padStart(2, '0')}-${String(dd).padStart(2, '0')}` === v
      }),
    // _payee: the value is a part of one line (text after "Pay", or the line beside it) with "or bearer / or order" removed
    payeeName: (v) => {
      const want = v.replace(/\s+/g, ' ').trim().toLowerCase()
      return want ? regions.filter((r) => r.text.replace(/\s+/g, ' ').toLowerCase().includes(want)) : []
    },
    // the bank is inferred (keyword and IFSC prefix), not read from one place: highlighted only when the name itself is in exactly one line
    bankName: (v) => {
      const want = v.replace(/[^A-Za-z0-9]/g, '').toUpperCase()
      return want ? regions.filter((r) => r.text.replace(/[^A-Za-z0-9]/g, '').toUpperCase().includes(want)) : []
    },
    amountWords: () => [], // several lines: handled separately below
  }

  const out = {} as Record<OcrFieldKey, FieldLocation>
  for (const key of Object.keys(matchers) as OcrFieldKey[]) {
    const f = result.fields[key]
    if (!f || f.status !== 'DETECTED' || !f.value) { out[key] = { field: key, status: 'NOT_EXTRACTED', boxes: [], matches: 0 }; continue }

    if (key === 'amountWords') {
      // _amount_words: lines with no digits and at least one number word, joined in reading order. Accepted only if that reproduces the value exactly.
      const parts = regions.filter((r) => !/\d/.test(r.text) && (r.text.toLowerCase().match(/[a-z]+/g) ?? []).some((w) => NUM_WORDS.has(w)))
      const joined = parts.map((r) => r.text.trim()).join(' ')
      if (parts.length === 0 || joined !== f.value) { out[key] = { field: key, status: 'NO_MATCH', boxes: [], matches: parts.length }; continue }
      const boxes = parts.map((r) => r.bbox)
      out[key] = boxes.every((b) => validBox(b, size))
        ? { field: key, status: 'LOCATED', boxes: boxes as Box[], matches: parts.length }
        : { field: key, status: 'NO_VALID_BOX', boxes: [], matches: parts.length }
      continue
    }

    const hits = matchers[key](f.value)
    if (hits.length === 0) out[key] = { field: key, status: 'NO_MATCH', boxes: [], matches: 0 }
    else if (hits.length > 1) out[key] = { field: key, status: 'AMBIGUOUS', boxes: [], matches: hits.length }
    else if (validBox(hits[0].bbox, size)) out[key] = { field: key, status: 'LOCATED', boxes: [hits[0].bbox as Box], matches: 1 }
    else out[key] = { field: key, status: 'NO_VALID_BOX', boxes: [], matches: 1 }
  }
  return out
}

/** Mirrors the AI service's ocr_min_field_confidence (0.90): below it a detected field is flagged for a human look. */
export const LOW_CONFIDENCE_BELOW = 0.9

export type FieldQuality = 'EXTRACTED' | 'LOW_CONFIDENCE' | 'UNAVAILABLE'

export function fieldQuality(status: string, confidence: number | null): FieldQuality {
  if (status !== 'DETECTED') return 'UNAVAILABLE'
  return confidence != null && confidence < LOW_CONFIDENCE_BELOW ? 'LOW_CONFIDENCE' : 'EXTRACTED'
}
