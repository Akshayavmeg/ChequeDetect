import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import * as api from '../lib/api'
import { ProcessingProgress } from './ProcessingProgress'

vi.mock('../lib/api', async (orig) => ({ ...(await orig<typeof api>()), getProgress: vi.fn() }))
const get = vi.mocked(api.getProgress)
const stage = (key: string, status: api.ProgressStage['status'], errorCode: string | null = null): api.ProgressStage => ({ key, label: key, status, errorCode, retryable: status === 'FAILED' })
const prog = (percent: number, stages: api.ProgressStage[], over: Partial<api.ChequeProgress> = {}): api.ChequeProgress => ({ chequeId: 'c1', percent, currentStage: null, allDone: false, anyFailed: false, stages, ...over })
beforeEach(() => vi.clearAllMocks())

describe('ProcessingProgress', () => {
  it('shows the real percentage, stage states and marks switched-off stages as skipped', async () => {
    get.mockResolvedValue(prog(33, [stage('UPLOAD', 'COMPLETED'), stage('OCR', 'PENDING'), stage('DUAL_OCR', 'SKIPPED')]))
    render(<ProcessingProgress chequeId="c1" token="t" />)
    expect(await screen.findByText('33%')).toBeInTheDocument()
    expect(screen.getByRole('progressbar')).toHaveAttribute('aria-valuenow', '33')
    expect(screen.getByText(/DUAL_OCR: skipped/)).toBeInTheDocument()
    expect(screen.queryByText(/Every enabled step/)).not.toBeInTheDocument() // no completion claim before 100%
  })
  it('offers retry only for a failed OCR and shows the error code', async () => {
    const retry = vi.fn()
    get.mockResolvedValue(prog(33, [stage('UPLOAD', 'COMPLETED'), stage('OCR', 'FAILED', 'AI_SERVICE_TIMEOUT')], { anyFailed: true }))
    render(<ProcessingProgress chequeId="c1" token="t" onRetryOcr={retry} />)
    expect(await screen.findByText(/failed \(AI_SERVICE_TIMEOUT\)/)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
    expect(retry).toHaveBeenCalled()
  })
  it('polls only while a stage is running and stops when done', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    get.mockResolvedValueOnce(prog(33, [stage('UPLOAD', 'COMPLETED'), stage('OCR', 'RUNNING')])).mockResolvedValue(prog(100, [stage('UPLOAD', 'COMPLETED'), stage('OCR', 'COMPLETED')], { allDone: true }))
    render(<ProcessingProgress chequeId="c1" token="t" />)
    await screen.findByText('33%')
    await vi.advanceTimersByTimeAsync(2100)
    expect(await screen.findByText('100%')).toBeInTheDocument()
    expect(screen.getByText(/Every enabled step has its result saved/)).toBeInTheDocument()
    const calls = get.mock.calls.length
    await vi.advanceTimersByTimeAsync(6000)
    expect(get.mock.calls.length).toBe(calls) // no polling once nothing is running
    vi.useRealTimers()
  })
  it('shows a retryable error when the progress cannot be read', async () => {
    get.mockRejectedValueOnce(new Error('x')).mockResolvedValue(prog(33, [stage('UPLOAD', 'COMPLETED')]))
    render(<ProcessingProgress chequeId="c1" token="t" />)
    await userEvent.click(await screen.findByRole('button', { name: 'Retry' }))
    await waitFor(() => expect(screen.getByText('33%')).toBeInTheDocument())
  })
})
