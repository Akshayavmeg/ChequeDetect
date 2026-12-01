import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { AlertCircle, AlertTriangle, CheckCircle2, FileText, Upload, X } from 'lucide-react'
import { PageHeader } from '../components/ui/PageHeader'
import { useAuth } from '../auth/AuthContext'
import { Badge } from '../components/ui/Badge'
import { Button } from '../components/ui/Button'
import { Card, CardHeader } from '../components/ui/Card'
import { EmptyState } from '../components/ui/EmptyState'
import { FileDropzone } from '../components/ui/FileDropzone'
import { LoadingState } from '../components/ui/LoadingState'
import { Table, type TableColumn } from '../components/ui/Table'
import { OcrResultPanel } from '../components/OcrResultPanel'
import { Modal } from '../components/ui/Modal'
import { ApiError, listCheques, startOcr, uploadCheque, type ChequePage, type ChequeRecord } from '../lib/api'
import { assessFile, qualityWarnings, type ImageQuality } from '../lib/imageQuality'
import { canProcessCheques } from '../lib/permissions'
import { formatDateTime } from '../lib/datetime'
import { formatBytes, validateFile } from '../lib/uploadValidation'

const PAGE_SIZE = 10
const TYPE_LABELS: Record<string, string> = { 'image/jpeg': 'JPEG', 'image/png': 'PNG', 'application/pdf': 'PDF' }

function columns(onOpen: (r: ChequeRecord) => void): TableColumn<ChequeRecord>[] {
  return [
  { key: 'file', header: 'File', render: (r) => <Link to={`/cheques/${r.chequeId}`} className="font-medium text-secondary hover:underline">{r.originalFilename}</Link> },
  { key: 'type', header: 'Type', render: (r) => TYPE_LABELS[r.contentType] ?? r.contentType },
  { key: 'size', header: 'Size', align: 'right', render: (r) => formatBytes(r.fileSizeBytes) },
  { key: 'status', header: 'Status', render: (r) => <Badge status={r.status as 'UPLOADED'} /> },
  { key: 'by', header: 'Uploaded by', render: (r) => r.uploadedBy },
  { key: 'at', header: 'Uploaded', render: (r) => formatDateTime(r.uploadedAt) },
  {
    key: 'ocr',
    header: 'Extraction',
    render: (r) => (
      <Button variant="secondary" className="!px-3 !py-1.5" onClick={() => onOpen(r)} aria-label={`View extraction for ${r.originalFilename}`}>
        View
      </Button>
    ),
  },
  ]
}

export function UploadPage() {
  const { token, user, logout } = useAuth()
  const canUpload = canProcessCheques(user?.role)

  const [file, setFile] = useState<File | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [progress, setProgress] = useState<number | null>(null) // null = not uploading
  const [success, setSuccess] = useState<ChequeRecord | null>(null)
  const [detail, setDetail] = useState<ChequeRecord | null>(null)
  const [quality, setQuality] = useState<ImageQuality | null>(null) // advisory only: never blocks or changes the upload

  const [page, setPage] = useState(0)
  const [records, setRecords] = useState<ChequePage | null>(null)
  const [listError, setListError] = useState<string | null>(null)
  const [loadingList, setLoadingList] = useState(true)

  const uploading = progress !== null
  const previewUrl = useMemo(() => (file && file.type.startsWith('image/') && typeof URL.createObjectURL === 'function' ? URL.createObjectURL(file) : null), [file])
  useEffect(() => () => { if (previewUrl) URL.revokeObjectURL(previewUrl) }, [previewUrl])

  const handleAuthFailure = useCallback(
    (err: unknown) => {
      if (err instanceof ApiError && err.status === 401) logout() // expired/invalid session
    },
    [logout],
  )

  const loadRecords = useCallback(
    async (target: number) => {
      if (!token) return
      setLoadingList(true)
      setListError(null)
      try {
        setRecords(await listCheques(token, target, PAGE_SIZE))
      } catch (err) {
        handleAuthFailure(err)
        setListError(err instanceof Error ? err.message : 'Could not load uploaded cheques.')
      } finally {
        setLoadingList(false)
      }
    },
    [token, handleAuthFailure],
  )

  useEffect(() => {
    void loadRecords(page)
  }, [loadRecords, page])

  // Measure the chosen image's resolution and sharpness in the browser (a read-only decode). The File itself is never changed.
  useEffect(() => {
    setQuality(null)
    if (!file) return
    let alive = true
    void assessFile(file).then((q) => { if (alive) setQuality(q) })
    return () => { alive = false }
  }, [file])
  const warnings = quality ? qualityWarnings(quality) : []

  function selectFile(next: File) {
    setSuccess(null)
    const problem = validateFile(next)
    if (problem) {
      setFile(null)
      setError(problem)
      return
    }
    setError(null)
    setFile(next)
  }

  async function submit() {
    if (!file || !token) return
    setError(null)
    setSuccess(null)
    setProgress(0)
    try {
      const created = await uploadCheque(token, file, setProgress)
      setSuccess(created)
      setFile(null)
      await startOcr(token, created.chequeId).catch(() => undefined) // reading starts automatically; the panel shows any failure and offers a retry
      setDetail(created)
      if (page === 0) await loadRecords(0)
      else setPage(0)
    } catch (err) {
      handleAuthFailure(err)
      setError(err instanceof Error ? err.message : 'The upload failed. Please try again.')
    } finally {
      setProgress(null)
    }
  }

  return (
    <div className="space-y-6">
      <PageHeader icon={Upload} title="Upload Cheque" subtitle={canUpload
            ? 'Upload a cheque image or PDF (JPEG, PNG or PDF, up to 10 MB). The original file is stored unchanged and reading starts automatically.'
            : 'You have view-only access. Uploaded cheque records are listed below.'} />

      {canUpload && (
        <div className="grid grid-cols-1 items-start gap-5 xl:grid-cols-[1fr_300px]">
        <Card>
          <CardHeader title="New upload" />
          <div className="space-y-4">
            <FileDropzone onFile={selectFile} disabled={uploading} />

            {file && (
              <div className="flex items-center justify-between gap-4 rounded-md border border-border px-4 py-3">
                <div className="flex min-w-0 items-center gap-3">
                  {previewUrl ? <img src={previewUrl} alt="Selected cheque preview" className="h-16 w-28 shrink-0 rounded-sm border border-border object-cover" /> : <FileText className="h-5 w-5 shrink-0 text-secondary" aria-hidden="true" />}
                  <div className="min-w-0">
                    <p className="truncate text-sm font-medium text-text-primary">{file.name}</p>
                    <p className="text-xs text-text-secondary">{formatBytes(file.size)}</p>
                  </div>
                </div>
                {!uploading && (
                  <button
                    type="button"
                    aria-label="Remove selected file"
                    onClick={() => setFile(null)}
                    className="rounded-sm p-1 text-text-secondary transition-colors duration-150 hover:bg-accent-light"
                  >
                    <X className="h-4 w-4" aria-hidden="true" />
                  </button>
                )}
              </div>
            )}

            {file && !uploading && warnings.length > 0 && (
              <div role="status" aria-label="Image quality" className="rounded-md bg-warning-bg px-4 py-3 text-sm text-warning">
                <p className="flex items-center gap-2 font-semibold">
                  <AlertTriangle className="h-4 w-4" aria-hidden="true" /> This image may be hard to read
                </p>
                <ul className="mt-2 list-disc space-y-1 pl-5">
                  {warnings.map((w) => (
                    <li key={w.kind} data-kind={w.kind}>{w.text}</li>
                  ))}
                </ul>
                <p className="mt-2 text-xs">You can still upload it. Values that cannot be read will need to be entered by hand. A clearer scan or photo gives better results.</p>
              </div>
            )}

            {uploading && (
              <div role="progressbar" aria-valuenow={progress} aria-valuemin={0} aria-valuemax={100} aria-label="Upload progress">
                <div className="h-2 overflow-hidden rounded-pill bg-accent-light">
                  <div className="h-full bg-secondary" style={{ width: `${progress}%` }} />
                </div>
                <p className="mt-2 text-xs text-text-secondary">Uploading… {progress}%</p>
              </div>
            )}

            {error && (
              <div role="alert" className="flex items-start gap-2 rounded-md bg-danger-bg px-4 py-3 text-sm text-danger">
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
                <span>{error}</span>
              </div>
            )}

            {success && (
              <div role="status" className="flex items-start gap-2 rounded-md bg-accent-light px-4 py-3 text-sm text-text-primary">
                <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-secondary" aria-hidden="true" />
                <span>
                  <strong className="font-semibold">{success.originalFilename}</strong> was uploaded successfully. Reading has started.{' '}
                  <Link to={`/cheques/${success.chequeId}`} className="font-medium text-secondary underline">View cheque details</Link>
                </span>
              </div>
            )}

            <div className="flex justify-end gap-3">
              {file && !uploading && (
                <Button variant="secondary" onClick={() => setFile(null)}>
                  Clear
                </Button>
              )}
              <Button onClick={submit} loading={uploading} disabled={!file}>
                Upload cheque
              </Button>
            </div>
          </div>
        </Card>
        <aside className="cd-card p-5" aria-label="What happens next">
          <h2 className="mb-3 font-semibold">What happens next</h2>
          <ol className="space-y-3 text-sm text-text-secondary">
            {['The original file is stored unchanged.', 'The cheque is read automatically (OCR).', 'You confirm or correct the values that matter.', 'Validation and, where enabled, fraud checks run on request.', 'A reviewer records an assessment. Nothing is approved, rejected or paid automatically.'].map((t, i) => (
              <li key={t} className="flex gap-3"><span className="flex h-6 w-6 flex-none items-center justify-center rounded-full bg-accent-light text-xs font-semibold text-secondary">{i + 1}</span>{t}</li>
            ))}
          </ol>
        </aside>
        </div>
      )}

      <Card>
        <CardHeader title="Uploaded cheques" />
        {loadingList && !records ? (
          <LoadingState label="Loading uploaded cheques…" />
        ) : listError ? (
          <div role="alert" className="space-y-3">
            <div className="flex items-start gap-2 rounded-md bg-danger-bg px-4 py-3 text-sm text-danger">
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
              <span>{listError}</span>
            </div>
            <Button variant="secondary" onClick={() => void loadRecords(page)}>
              Retry
            </Button>
          </div>
        ) : records && records.content.length === 0 ? (
          <EmptyState title="No cheques uploaded yet" description="Uploaded cheques will appear here." />
        ) : records ? (
          <div className="space-y-4">
            <Table columns={columns(setDetail)} rows={records.content} getRowKey={(r) => r.chequeId} />
            <div className="flex items-center justify-between text-sm text-text-secondary">
              <span>
                Page {records.page + 1} of {Math.max(records.totalPages, 1)} · {records.totalElements} total
              </span>
              <div className="flex gap-3">
                <Button variant="secondary" disabled={page === 0 || loadingList} onClick={() => setPage(page - 1)}>
                  Previous
                </Button>
                <Button variant="secondary" disabled={page + 1 >= records.totalPages || loadingList} onClick={() => setPage(page + 1)}>
                  Next
                </Button>
              </div>
            </div>
          </div>
        ) : null}
      </Card>
      <Modal open={detail !== null} title="Cheque extraction" wide onClose={() => setDetail(null)}>
        {detail && token && (
          <OcrResultPanel
            key={detail.chequeId}
            chequeId={detail.chequeId}
            token={token}
            canStart={canUpload}
            onChanged={() => void loadRecords(page)}
          />
        )}
      </Modal>
    </div>
  )
}
