import { render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { WorkflowProgress } from './WorkflowProgress'

vi.mock('../lib/api', async (orig) => ({
  ...(await orig<typeof api>()),
  getAnalysisStages: vi.fn(), getConfirmations: vi.fn(), getDualOcr: vi.fn(), getDualOcrStatus: vi.fn(), getFraudReferral: vi.fn(), getValidation: vi.fn(),
}))
const m = vi.mocked(api)

const stage = (id: string) => document.querySelector(`[data-stage="${id}"]`) as HTMLElement

beforeEach(() => {
  vi.clearAllMocks()
  m.getDualOcrStatus.mockResolvedValue({ enabled: false })
  m.getConfirmations.mockResolvedValue({ chequeId: 'c', fields: [] })
  m.getValidation.mockResolvedValue({ chequeId: 'c', status: 'COMPLETED' } as api.ValidationRun)
  m.getFraudReferral.mockResolvedValue({ chequeId: 'c', status: 'NOT_ANALYSED' })
  m.getAnalysisStages.mockResolvedValue({ m6: { status: 'COMPLETED', reason: null }, m7: { status: 'INSUFFICIENT_DATA', reason: 'INSUFFICIENT_HISTORY' }, autoAfterValidation: false })
})

describe('WorkflowProgress', () => {
  it('shows all eight stages with the statuses actually returned', async () => {
    render(<WorkflowProgress chequeId="c" token="t" ocrStatus="OCR_COMPLETED" refreshKey={0} />)
    await screen.findByText('M7 anomaly analysis')
    expect(document.querySelectorAll('[data-stage]')).toHaveLength(8)
    expect(stage('upload')).toHaveAttribute('data-status', 'COMPLETED')
    expect(stage('ocr')).toHaveAttribute('data-status', 'COMPLETED')
    expect(stage('dual')).toHaveAttribute('data-status', 'DISABLED')
    expect(stage('m5')).toHaveAttribute('data-status', 'COMPLETED')
    expect(stage('m6')).toHaveAttribute('data-status', 'COMPLETED')
    expect(stage('m7')).toHaveAttribute('data-status', 'INSUFFICIENT_DATA')
    expect(stage('m7')).toHaveTextContent('Insufficient data')
    expect(stage('m9')).toHaveAttribute('data-status', 'PENDING')
  })

  it('does not pretend later stages ran when OCR failed, and never invents a status it could not read', async () => {
    m.getAnalysisStages.mockRejectedValue(new api.ApiError(500, 'x'))
    render(<WorkflowProgress chequeId="c" token="t" ocrStatus="OCR_FAILED" refreshKey={0} />)
    await screen.findByText('M7 anomaly analysis')
    expect(stage('ocr')).toHaveAttribute('data-status', 'FAILED')
    expect(stage('m5')).toHaveAttribute('data-status', 'PENDING')
    expect(stage('m6')).toHaveAttribute('data-status', 'UNAVAILABLE')
    expect(m.getValidation).not.toHaveBeenCalled()
  })

  it('shows disabled modules as Disabled and a referred cheque as awaiting review', async () => {
    m.getAnalysisStages.mockResolvedValue({ m6: { status: 'DISABLED', reason: 'MODULE_DISABLED' }, m7: { status: 'DISABLED', reason: 'MODULE_DISABLED' }, autoAfterValidation: false })
    m.getFraudReferral.mockResolvedValue({ chequeId: 'c', status: 'REFERRED_FOR_REVIEW' })
    render(<WorkflowProgress chequeId="c" token="t" ocrStatus="OCR_COMPLETED" refreshKey={0} />)
    await screen.findByText('M6 evidence analysis')
    expect(stage('m6')).toHaveAttribute('data-status', 'DISABLED')
    expect(stage('m9')).toHaveAttribute('data-status', 'PROCESSING')
  })
})
