import { describe, expect, it } from 'vitest'
import type { OcrExtraction, OcrField, OcrFieldKey } from './api'
import { fieldQuality, locateFields, validBox, LOW_CONFIDENCE_BELOW } from './fieldLocator'

// Invented text lines and numbers only. No cheque image, no real data.
const miss: OcrField = { value: null, confidence: null, status: 'NOT_FOUND', verification: 'UNVERIFIED_HEURISTIC' }
const det = (value: string, confidence: number | null = 0.95): OcrField => ({ value, confidence, status: 'DETECTED', verification: 'UNVERIFIED_HEURISTIC' })
const line = (text: string, bbox: number[], page = 1) => ({ page, text, confidence: 0.9, bbox })
const make = (fields: Partial<Record<OcrFieldKey, OcrField>>, regions: ReturnType<typeof line>[], selectedPage = 1): OcrExtraction => ({
  engineUsed: 'x', pageCount: 1, selectedPage, ocrConfidence: 0.9, processingMs: 1, manualReview: { recommended: false, reasons: [] }, regions,
  fields: { chequeNumber: miss, bankName: miss, ifsc: miss, accountNumber: miss, payeeName: miss, amountNumeric: miss, amountWords: miss, chequeDate: miss, ...fields },
})
const SIZE = { width: 1000, height: 500 }

describe('validBox', () => {
  it('accepts a proper box and refuses anything malformed', () => {
    expect(validBox([10, 20, 110, 60])).toBe(true)
    for (const bad of [null, undefined, [], [1, 2, 3], [1, 2, 3, 4, 5], [10, 10, 10, 20], [10, 10, 5, 20], [10, 10, 20, 10], [-1, 0, 5, 5], [0, 0, NaN, 5], [0, 0, Infinity, 5], ['1', 2, 3, 4]]) {
      expect(validBox(bad as unknown)).toBe(false)
    }
  })
  it('refuses a box outside the page when the page size is known (one pixel of tolerance)', () => {
    expect(validBox([0, 0, 1001, 500], SIZE)).toBe(true)
    expect(validBox([0, 0, 1002, 500], SIZE)).toBe(false)
    expect(validBox([0, 0, 1000, 502], SIZE)).toBe(false)
  })
})

describe('locateFields: uniquely matched fields get the OCR line box', () => {
  it('locates cheque number, IFSC, account and payee from their own lines', () => {
    const r = make(
      { chequeNumber: det('123456'), ifsc: det('UTIB0001234'), accountNumber: det('912345678901'), payeeName: det('Test Payee Alpha') },
      [
        line('Pay: Test Payee Alpha or bearer', [100, 100, 500, 140]),
        line('IFSC: UTIB 0001234', [100, 10, 300, 40]),
        line('A/c 9123-4567 8901', [100, 50, 300, 80]),
        line('123456 7890 45', [100, 450, 400, 490]),
      ],
    )
    const l = locateFields(r, SIZE)
    expect(l.chequeNumber).toMatchObject({ status: 'LOCATED', boxes: [[100, 450, 400, 490]] })
    expect(l.ifsc).toMatchObject({ status: 'LOCATED', boxes: [[100, 10, 300, 40]] })
    expect(l.accountNumber).toMatchObject({ status: 'LOCATED', boxes: [[100, 50, 300, 80]] })
    expect(l.payeeName).toMatchObject({ status: 'LOCATED', boxes: [[100, 100, 500, 140]] })
    expect(l.bankName.status).toBe('NOT_EXTRACTED')
  })

  it('returns the engine box unchanged: no padding, rounding or scaling', () => {
    const r = make({ ifsc: det('UTIB0001234') }, [line('UTIB0001234', [13, 27, 211, 59])])
    expect(locateFields(r, SIZE).ifsc.boxes).toEqual([[13, 27, 211, 59]])
  })

  it('locates the amount in figures and the date after the same normalisation the extractor applies', () => {
    const r = make(
      { amountNumeric: det('15000.50'), chequeDate: det('2026-05-12') },
      [line('Rs. ₹15,000.50/-', [600, 200, 900, 240]), line('12 05 2026', [700, 20, 900, 50]), line('Some other text', [10, 10, 90, 30])],
    )
    const l = locateFields(r, SIZE)
    expect(l.amountNumeric).toMatchObject({ status: 'LOCATED', boxes: [[600, 200, 900, 240]] })
    expect(l.chequeDate).toMatchObject({ status: 'LOCATED', boxes: [[700, 20, 900, 50]] })
  })

  it('reconstructs the amount in words from several lines only when that reproduces the value exactly', () => {
    const regions = [line('Rupees Fifteen Thousand', [100, 150, 500, 180]), line('Five Hundred Only', [100, 185, 400, 215]), line('Not words here', [100, 300, 300, 330])]
    const ok = locateFields(make({ amountWords: det('Rupees Fifteen Thousand Five Hundred Only') }, regions), SIZE)
    expect(ok.amountWords).toMatchObject({ status: 'LOCATED', boxes: [[100, 150, 500, 180], [100, 185, 400, 215]] })
    const bad = locateFields(make({ amountWords: det('Rupees Fifteen Thousand') }, regions), SIZE)
    expect(bad.amountWords.status).toBe('NO_MATCH')
    expect(bad.amountWords.boxes).toEqual([])
  })

  it('takes the first six digits of a longer digit run for the cheque number', () => {
    const r = make({ chequeNumber: det('123456') }, [line('1234567890', [100, 450, 400, 490])])
    expect(locateFields(r, SIZE).chequeNumber.status).toBe('LOCATED')
  })
})

describe('locateFields: no highlight unless the location is certain', () => {
  it('does not highlight a value that appears in more than one line, and says how many', () => {
    const r = make({ ifsc: det('UTIB0001234') }, [line('UTIB0001234', [1, 1, 50, 20]), line('Branch UTIB0001234', [1, 100, 80, 120])])
    expect(locateFields(r, SIZE).ifsc).toEqual({ field: 'ifsc', status: 'AMBIGUOUS', boxes: [], matches: 2 })
  })

  it('does not highlight a value that is in no line', () => {
    const r = make({ payeeName: det('Nobody Here') }, [line('Something else', [1, 1, 50, 20])])
    expect(locateFields(r, SIZE).payeeName).toEqual({ field: 'payeeName', status: 'NO_MATCH', boxes: [], matches: 0 })
  })

  it('does not highlight when the matching line has no valid bounding box', () => {
    for (const bad of [[], [1, 2, 3], [10, 10, 10, 10], [5, 5, 2, 9], [0, 0, 5000, 10]]) {
      const r = make({ ifsc: det('UTIB0001234') }, [line('UTIB0001234', bad)])
      const l = locateFields(r, SIZE).ifsc
      expect(l.status).toBe('NO_VALID_BOX')
      expect(l.boxes).toEqual([])
    }
  })

  it('has nothing to locate for a field that was not extracted', () => {
    const r = make({}, [line('UTIB0001234', [1, 1, 50, 20])])
    const l = locateFields(r, SIZE)
    for (const k of Object.keys(l) as OcrFieldKey[]) expect(l[k]).toEqual({ field: k, status: 'NOT_EXTRACTED', boxes: [], matches: 0 })
  })

  it('treats the bank as located only when its name is in exactly one line', () => {
    const one = make({ bankName: det('AXIS BANK', null) }, [line('Axis Bank Ltd', [1, 1, 50, 20]), line('Other', [1, 30, 50, 50])])
    expect(locateFields(one, SIZE).bankName.status).toBe('LOCATED')
    const two = make({ bankName: det('AXIS BANK', null) }, [line('AXIS BANK', [1, 1, 50, 20]), line('axis bank branch', [1, 30, 90, 50])])
    expect(locateFields(two, SIZE).bankName.status).toBe('AMBIGUOUS')
    const inferred = make({ bankName: det('AXIS BANK', null) }, [line('UTIB0001234', [1, 1, 50, 20])])   // inferred from the IFSC prefix, never printed as a name
    expect(locateFields(inferred, SIZE).bankName.status).toBe('NO_MATCH')
  })

  it('ignores lines from pages other than the selected one', () => {
    const r = make({ ifsc: det('UTIB0001234') }, [line('UTIB0001234', [1, 1, 50, 20], 2)], 1)
    expect(locateFields(r, SIZE).ifsc.status).toBe('NO_MATCH')
    const r2 = make({ ifsc: det('UTIB0001234') }, [line('UTIB0001234', [1, 1, 50, 20], 2)], 2)
    expect(locateFields(r2, SIZE).ifsc.status).toBe('LOCATED')
  })

  it('refuses an impossible date and a value that does not match the date digits', () => {
    const r = make({ chequeDate: det('2026-05-12') }, [line('31 02 2026', [1, 1, 90, 20]), line('13 05 2026', [1, 30, 90, 50])])
    expect(locateFields(r, SIZE).chequeDate.status).toBe('NO_MATCH')
  })
})

describe('locateFields: the extractor\'s page-position filters apply when the page size is known', () => {
  it('uses the bottom band for the cheque number so a number printed higher up is not confused with it', () => {
    const r = make({ chequeNumber: det('123456') }, [line('Ref 123456', [10, 20, 200, 50]), line('123456 7890', [10, 440, 300, 480])])
    expect(locateFields(r, SIZE).chequeNumber).toMatchObject({ status: 'LOCATED', boxes: [[10, 440, 300, 480]] })   // with the size: only the bottom line is a candidate
    expect(locateFields(r, null).chequeNumber.status).toBe('AMBIGUOUS')                                              // without it: both match, so nothing is guessed
  })
})

describe('fieldQuality', () => {
  it('separates extracted, low-confidence and unavailable fields', () => {
    expect(LOW_CONFIDENCE_BELOW).toBe(0.9)
    expect(fieldQuality('DETECTED', 0.9)).toBe('EXTRACTED')
    expect(fieldQuality('DETECTED', 0.899)).toBe('LOW_CONFIDENCE')
    expect(fieldQuality('DETECTED', 0.2)).toBe('LOW_CONFIDENCE')
    expect(fieldQuality('DETECTED', null)).toBe('EXTRACTED')     // an indicative field with no confidence number
    expect(fieldQuality('NOT_FOUND', null)).toBe('UNAVAILABLE')
    expect(fieldQuality('UNSUPPORTED', null)).toBe('UNAVAILABLE')
  })
})
