import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { locateFields } from '../lib/fieldLocator'
import { ChequeImageViewer } from './ChequeImageViewer'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), fetchChequeImage: vi.fn() }))
const fetchImage = vi.mocked(api.fetchChequeImage)

// Invented text lines and a generic byte blob. No cheque image, no real data.
const miss: api.OcrField = { value: null, confidence: null, status: 'NOT_FOUND', verification: 'UNVERIFIED_HEURISTIC' }
const det = (value: string, confidence: number | null): api.OcrField => ({ value, confidence, status: 'DETECTED', verification: 'UNVERIFIED_HEURISTIC' })
const result: api.OcrExtraction = {
  engineUsed: 'x', pageCount: 1, selectedPage: 1, ocrConfidence: 0.9, processingMs: 1, manualReview: { recommended: false, reasons: [] },
  regions: [
    { page: 1, text: 'UTIB0001234', confidence: 0.9, bbox: [100, 20, 300, 60] },
    { page: 1, text: 'Pay: Test Payee Alpha', confidence: 0.9, bbox: [110, 120, 520, 170] },
    { page: 1, text: 'A/c 912345678901', confidence: 0.9, bbox: [110, 200, 400, 240] },
    { page: 1, text: 'Ref 912345678901', confidence: 0.9, bbox: [110, 260, 400, 300] },   // a second line holding the same digits: the account is ambiguous
  ],
  fields: { chequeNumber: miss, bankName: miss, ifsc: det('UTIB0001234', 0.98), accountNumber: det('912345678901', 0.95), payeeName: det('Test Payee Alpha', 0.62), amountNumeric: miss, amountWords: miss, chequeDate: miss },
}
const SIZE = { width: 1000, height: 500 }
const blob = new Blob([new Uint8Array([0x89, 0x50, 0x4e, 0x47, 1, 2, 3])], { type: 'image/png' })
let created: Blob[] = []
let revoked: string[] = []

beforeEach(() => {
  vi.clearAllMocks()
  created = []; revoked = []
  URL.createObjectURL = vi.fn((b: Blob | MediaSource) => { created.push(b as Blob); return 'blob:cheque-1' })
  URL.revokeObjectURL = vi.fn((u: string) => { revoked.push(u) })
  fetchImage.mockResolvedValue(blob)
})
afterEach(() => vi.restoreAllMocks())

function setup(onImageState = vi.fn(), active: api.OcrFieldKey | null = null) {
  const locations = locateFields(result, SIZE)
  const view = render(<ChequeImageViewer chequeId="c1" token="t" result={result} locations={locations} activeField={active} onImageState={onImageState} />)
  return { ...view, onImageState }
}
async function loaded(onImageState = vi.fn(), active: api.OcrFieldKey | null = null) {
  const s = setup(onImageState, active)
  const img = (await screen.findByRole('img')) as HTMLImageElement
  Object.defineProperty(img, 'naturalWidth', { value: SIZE.width })
  Object.defineProperty(img, 'naturalHeight', { value: SIZE.height })
  fireEvent.load(img)
  return { ...s, img }
}

describe('ChequeImageViewer', () => {
  it('shows the uploaded image exactly as stored: the fetched bytes, with the user token, never re-encoded', async () => {
    const { img } = await loaded()
    expect(fetchImage).toHaveBeenCalledWith('t', 'c1')
    expect(created).toEqual([blob])
    expect(created[0]).toBe(blob)                       // the very same bytes become the picture
    expect(img.getAttribute('src')).toBe('blob:cheque-1')
    expect(img.getAttribute('alt')).toMatch(/uploaded cheque/)
  })

  it('draws the outlines as a SEPARATE layer in the image\'s own pixel coordinates, at the engine\'s exact boxes', async () => {
    const { img, onImageState } = await loaded()
    expect(onImageState).toHaveBeenLastCalledWith('ready', SIZE)
    const svg = screen.getByTestId('highlight-layer')
    expect(svg.getAttribute('viewBox')).toBe('0 0 1000 500')
    expect(svg.getAttribute('preserveAspectRatio')).toBe('none')
    expect(img.contains(svg)).toBe(false)                // the layer sits beside the picture, not in it
    expect(svg.parentElement).toBe(img.parentElement)
    const boxes = screen.getAllByTestId('field-box')
    const byField = Object.fromEntries(boxes.map((b) => [b.getAttribute('data-field'), b]))
    expect(Object.keys(byField).sort()).toEqual(['ifsc', 'payeeName'])    // the ambiguous account number and every missing field get no outline
    const ifsc = byField.ifsc
    expect([ifsc.getAttribute('x'), ifsc.getAttribute('y'), ifsc.getAttribute('width'), ifsc.getAttribute('height')]).toEqual(['100', '20', '200', '40'])
    const payee = byField.payeeName
    expect([payee.getAttribute('x'), payee.getAttribute('y'), payee.getAttribute('width'), payee.getAttribute('height')]).toEqual(['110', '120', '410', '50'])
  })

  it('distinguishes extracted (light green, solid) from low-confidence (light amber, dashed) outlines, with a visible legend', async () => {
    await loaded()
    const ifsc = screen.getAllByTestId('field-box').find((b) => b.getAttribute('data-field') === 'ifsc')!
    const payee = screen.getAllByTestId('field-box').find((b) => b.getAttribute('data-field') === 'payeeName')!
    expect(ifsc.getAttribute('data-quality')).toBe('EXTRACTED')
    expect(ifsc.getAttribute('fill')).toContain('134, 239, 172')
    expect(ifsc.getAttribute('stroke')).toBe('#15803d')
    expect(ifsc.getAttribute('stroke-dasharray')).toBeNull()
    expect(payee.getAttribute('data-quality')).toBe('LOW_CONFIDENCE')
    expect(payee.getAttribute('fill')).toContain('252, 211, 77')
    expect(payee.getAttribute('stroke')).toBe('#b45309')
    expect(payee.getAttribute('stroke-dasharray')).toBe('6 4')
    expect(payee.getAttribute('vector-effect')).toBe('non-scaling-stroke')
    expect(screen.getByText('Extracted')).toBeInTheDocument()
    expect(screen.getByText('Low confidence')).toBeInTheDocument()
    expect(screen.getByText(/No outline: location not identified/)).toBeInTheDocument()
  })

  it('stays aligned when zooming: only the wrapper width changes, the layer and every box are untouched', async () => {
    await loaded()
    const wrapper = screen.getByTestId('image-wrapper')
    const before = screen.getByTestId('highlight-layer').outerHTML
    expect(wrapper.style.width).toBe('100%')
    await userEvent.click(screen.getByRole('button', { name: 'Zoom in' }))
    expect(wrapper.style.width).toBe('150%')
    expect(screen.getByText('150%')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Zoom in' }))
    await userEvent.click(screen.getByRole('button', { name: 'Zoom in' }))
    await userEvent.click(screen.getByRole('button', { name: 'Zoom in' }))
    expect(wrapper.style.width).toBe('300%')
    expect(screen.getByRole('button', { name: 'Zoom in' })).toBeDisabled()
    expect(screen.getByTestId('highlight-layer').outerHTML).toBe(before)       // identical coordinates at every zoom
    await userEvent.click(screen.getByRole('button', { name: 'Fit to width' }))
    expect(wrapper.style.width).toBe('100%')
    await userEvent.click(screen.getByRole('button', { name: 'Zoom out' }))
    await userEvent.click(screen.getByRole('button', { name: 'Zoom out' }))
    expect(wrapper.style.width).toBe('50%')
    expect(screen.getByRole('button', { name: 'Zoom out' })).toBeDisabled()
    expect(screen.getByTestId('highlight-layer').outerHTML).toBe(before)
    expect(URL.createObjectURL).toHaveBeenCalledTimes(1)                        // zooming never reloads or re-encodes the image
  })

  it('thickens the outline of the field the user is pointing at in the table', async () => {
    await loaded(vi.fn(), 'ifsc')
    const widths = Object.fromEntries(screen.getAllByTestId('field-box').map((b) => [b.getAttribute('data-field'), b.getAttribute('stroke-width')]))
    expect(widths).toEqual({ ifsc: '4', payeeName: '2' })
  })

  it('draws nothing until the image has loaded (no guessing without its size)', async () => {
    setup()
    await screen.findByRole('img')
    expect(screen.queryByTestId('highlight-layer')).not.toBeInTheDocument()
    expect(screen.queryAllByTestId('field-box')).toHaveLength(0)
  })

  it('explains a PDF and offers no outlines or zoom', async () => {
    fetchImage.mockResolvedValue(new Blob(['%PDF-1.4'], { type: 'application/pdf' }))
    const { onImageState } = setup()
    expect(await screen.findByText(/This file is a PDF/)).toBeInTheDocument()
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Zoom in' })).not.toBeInTheDocument()
    expect(onImageState).toHaveBeenLastCalledWith('pdf', null)
    expect(URL.createObjectURL).not.toHaveBeenCalled()
  })

  it('explains when the account may not view the image, and when it simply could not be loaded', async () => {
    fetchImage.mockRejectedValue(new api.ApiError(403, 'You can only view the image of a cheque you uploaded.'))
    const first = setup()
    expect(await screen.findByText(/not available to your account/)).toBeInTheDocument()
    expect(first.onImageState).toHaveBeenLastCalledWith('denied', null)
    first.unmount()
    fetchImage.mockRejectedValue(new api.ApiError(500, 'boom'))
    const second = setup()
    expect(await screen.findByText(/could not be loaded/)).toBeInTheDocument()
    expect(second.onImageState).toHaveBeenLastCalledWith('error', null)
  })

  it('releases the image URL when it is closed', async () => {
    const { unmount } = await loaded()
    unmount()
    await waitFor(() => expect(revoked).toEqual(['blob:cheque-1']))
  })
})
