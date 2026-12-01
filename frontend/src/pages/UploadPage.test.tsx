import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../auth/AuthContext'
import * as quality from '../lib/imageQuality'
import * as api from '../lib/api'
import { UploadPage } from './UploadPage'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), listCheques: vi.fn(), uploadCheque: vi.fn(), startOcr: vi.fn(), getOcr: vi.fn() }))
vi.mock('../lib/imageQuality', async (orig) => ({ ...(await orig<typeof quality>()), assessFile: vi.fn() }))
const assessFile = vi.mocked(quality.assessFile)
const listCheques = vi.mocked(api.listCheques)
const uploadCheque = vi.mocked(api.uploadCheque)
const startOcr = vi.mocked(api.startOcr)
const getOcr = vi.mocked(api.getOcr)

const record: api.ChequeRecord = {
  chequeId: '1', status: 'UPLOADED', originalFilename: 'first.png', contentType: 'image/png',
  fileSizeBytes: 2048, uploadedBy: 'admin.demo', uploadedAt: '2026-11-27T10:00:00Z',
}
const page = (content: api.ChequeRecord[]): api.ChequePage => ({ content, page: 0, size: 10, totalElements: content.length, totalPages: 1 })

function renderAs(role: 'ADMIN' | 'OPERATOR' | 'REVIEWER') {
  sessionStorage.setItem('massmutual.session', JSON.stringify({ username: `${role.toLowerCase()}.demo`, role, accessToken: 't' }))
  return render(
    <MemoryRouter>
      <AuthProvider>
        <UploadPage />
      </AuthProvider>
    </MemoryRouter>,
  )
}
const user = () => userEvent.setup({ applyAccept: false })
const pick = (name: string, type: string, size = 100) => new File([new Uint8Array(size)], name, { type })

beforeEach(() => {
  sessionStorage.clear()
  localStorage.clear()
  vi.clearAllMocks()
  assessFile.mockResolvedValue(null)   // by default nothing could be measured: no warning
  listCheques.mockResolvedValue(page([]))
  startOcr.mockResolvedValue(undefined)
  getOcr.mockResolvedValue({ chequeId: '1', status: 'OCR_PROCESSING', errorCode: null, retryable: false, processedAt: null, manualReviewRecommended: null, result: null })
})

describe('UploadPage', () => {
  it('shows the empty state when nothing is uploaded', async () => {
    renderAs('OPERATOR')
    expect(await screen.findByText('No cheques uploaded yet')).toBeInTheDocument()
  })

  it('lists existing records', async () => {
    listCheques.mockResolvedValue(page([record]))
    renderAs('OPERATOR')
    expect(await screen.findByText('first.png')).toBeInTheDocument()
    expect(screen.getByText('Uploaded', { selector: 'span' })).toBeInTheDocument()
  })

  it('shows an error when the list cannot be loaded', async () => {
    listCheques.mockRejectedValue(new Error('Could not load uploaded cheques.'))
    renderAs('OPERATOR')
    expect(await screen.findByText('Could not load uploaded cheques.')).toBeInTheDocument()
  })

  it('rejects an unsupported file type without calling the server', async () => {
    renderAs('OPERATOR')
    await user().upload(screen.getByLabelText('Cheque file'), pick('notes.txt', 'text/plain'))
    expect(await screen.findByRole('alert')).toHaveTextContent('Only JPEG, PNG and PDF')
    expect(uploadCheque).not.toHaveBeenCalled()
    expect(screen.getByRole('button', { name: 'Upload cheque' })).toBeDisabled()
  })

  it('rejects a file over 10 MB', async () => {
    renderAs('OPERATOR')
    await user().upload(screen.getByLabelText('Cheque file'), pick('big.png', 'image/png', 10 * 1024 * 1024 + 1))
    expect(await screen.findByRole('alert')).toHaveTextContent('10 MB')
  })

  it('uploads a valid file, shows success and refreshes the list', async () => {
    uploadCheque.mockResolvedValue(record)
    renderAs('OPERATOR')
    const u = user()
    await u.upload(screen.getByLabelText('Cheque file'), pick('first.png', 'image/png'))
    await u.click(screen.getByRole('button', { name: 'Upload cheque' }))
    expect(await screen.findByRole('status')).toHaveTextContent('first.png was uploaded successfully.')
    expect(uploadCheque).toHaveBeenCalledOnce()
    await waitFor(() => expect(listCheques).toHaveBeenCalledTimes(2))
    expect(startOcr).toHaveBeenCalledWith('t', '1') // reading starts automatically after upload
    expect(await screen.findByText(/Reading the cheque/)).toBeInTheDocument()
  })

  it('shows the server error message when the upload fails', async () => {
    uploadCheque.mockRejectedValue(new api.ApiError(400, 'The image is corrupted or cannot be read.'))
    renderAs('OPERATOR')
    const u = user()
    await u.upload(screen.getByLabelText('Cheque file'), pick('x.jpg', 'image/jpeg'))
    await u.click(screen.getByRole('button', { name: 'Upload cheque' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('The image is corrupted or cannot be read.')
  })

  it('is view-only for reviewers', async () => {
    listCheques.mockResolvedValue(page([record]))
    renderAs('REVIEWER')
    expect(await screen.findByText('first.png')).toBeInTheDocument()
    expect(screen.queryByLabelText('Cheque file')).not.toBeInTheDocument()
    expect(screen.getByText(/view-only access/)).toBeInTheDocument()
  })

  it('offers an administrator no upload control even if the page is reached', async () => {
    listCheques.mockResolvedValue(page([record]))
    renderAs('ADMIN')
    expect(await screen.findByText('first.png')).toBeInTheDocument()
    expect(screen.queryByLabelText('Cheque file')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Upload cheque' })).not.toBeInTheDocument()
    expect(screen.getByText(/view-only access/)).toBeInTheDocument()
  })

  describe('image quality warning', () => {
    const q = (over: Partial<quality.ImageQuality>): quality.ImageQuality => ({
      width: 2400, height: 1100, resolution: { level: 'OK', longSidePx: 2400, estimatedTextHeightPx: 49 }, blur: { level: 'OK', sharpness: 2000 }, ...over,
    })
    const LOW = q({ width: 692, height: 388, resolution: { level: 'VERY_LOW', longSidePx: 692, estimatedTextHeightPx: 14 } })
    const BLURRY = q({ blur: { level: 'BLURRY', sharpness: 120 } })

    it('warns about low resolution without blocking: the upload button stays enabled and the very same file is sent', async () => {
      assessFile.mockResolvedValue(LOW)
      uploadCheque.mockResolvedValue(record)
      renderAs('OPERATOR')
      const u = user()
      const file = pick('small.png', 'image/png')
      await u.upload(screen.getByLabelText('Cheque file'), file)
      const warning = await screen.findByRole('status', { name: 'Image quality' })
      expect(warning).toHaveTextContent('This image may be hard to read')
      expect(warning).toHaveTextContent('Low resolution: 692 × 388 px')
      expect(warning).toHaveTextContent('You can still upload it')
      expect(warning.querySelector('[data-kind="blur"]')).toBeNull()                      // only the resolution problem is reported
      expect(screen.getByRole('button', { name: 'Upload cheque' })).toBeEnabled()
      await u.click(screen.getByRole('button', { name: 'Upload cheque' }))
      await waitFor(() => expect(uploadCheque).toHaveBeenCalledOnce())
      expect(uploadCheque.mock.calls[0][1]).toBe(file)                                    // the original File object, untouched
      expect(assessFile).toHaveBeenCalledWith(file)
    })

    it('reports blur separately from resolution', async () => {
      assessFile.mockResolvedValue(BLURRY)
      renderAs('OPERATOR')
      await user().upload(screen.getByLabelText('Cheque file'), pick('soft.png', 'image/png'))
      const warning = await screen.findByRole('status', { name: 'Image quality' })
      expect(warning.querySelector('[data-kind="blur"]')).toHaveTextContent('looks blurry (sharpness 120')
      expect(warning.querySelector('[data-kind="resolution"]')).toBeNull()
      expect(screen.getByRole('button', { name: 'Upload cheque' })).toBeEnabled()
    })

    it('can report both problems at once', async () => {
      assessFile.mockResolvedValue({ ...LOW, blur: { level: 'BLURRY', sharpness: 90 } })
      renderAs('OPERATOR')
      await user().upload(screen.getByLabelText('Cheque file'), pick('both.png', 'image/png'))
      const warning = await screen.findByRole('status', { name: 'Image quality' })
      expect(warning.querySelectorAll('li')).toHaveLength(2)
    })

    it('shows no warning for a good image, for a file that cannot be measured, or after the file is removed', async () => {
      assessFile.mockResolvedValue(q({}))
      renderAs('OPERATOR')
      const u = user()
      await u.upload(screen.getByLabelText('Cheque file'), pick('good.png', 'image/png'))
      await screen.findByText('good.png')
      await waitFor(() => expect(assessFile).toHaveBeenCalled())
      expect(screen.queryByRole('status', { name: 'Image quality' })).not.toBeInTheDocument()
      assessFile.mockResolvedValue(LOW)
      await u.upload(screen.getByLabelText('Cheque file'), pick('low.png', 'image/png'))
      expect(await screen.findByRole('status', { name: 'Image quality' })).toBeInTheDocument()
      await u.click(screen.getByRole('button', { name: 'Remove selected file' }))
      expect(screen.queryByRole('status', { name: 'Image quality' })).not.toBeInTheDocument()
      assessFile.mockResolvedValue(null)                                                  // a PDF or an undecodable file
      await u.upload(screen.getByLabelText('Cheque file'), pick('doc.pdf', 'application/pdf'))
      await screen.findByText('doc.pdf')
      expect(screen.queryByRole('status', { name: 'Image quality' })).not.toBeInTheDocument()
    })

    it('does not run for a file that fails the existing validation, and leaves that behaviour unchanged', async () => {
      renderAs('OPERATOR')
      await user().upload(screen.getByLabelText('Cheque file'), pick('notes.txt', 'text/plain'))
      expect(await screen.findByRole('alert')).toHaveTextContent('Only JPEG, PNG and PDF')
      expect(assessFile).not.toHaveBeenCalled()
    })
  })
})
