import { Link } from 'react-router-dom'
import { useState } from 'react'
import { Copy, Eye, MoreHorizontal, ThumbsDown, ThumbsUp, Trash2 } from 'lucide-react'
import { DeleteChequeDialog } from './DeleteChequeDialog'
import { useAuth } from '../auth/AuthContext'
import { DecisionDialog } from './ReviewerDecision'
import { getChequeReviewState, type ReviewDecision } from '../lib/api'
import { Badge } from './ui/Badge'
import { usePopover } from './ui/Header'
import type { ChequeRecord } from '../lib/api'
import { formatDateTime } from '../lib/datetime'

export const STATUS_FILTERS = [
  { id: 'ALL', label: 'All' },
  { id: 'UPLOADED', label: 'Uploaded' },
  { id: 'OCR_PROCESSING', label: 'Reading' },
  { id: 'OCR_COMPLETED', label: 'Read' },
  { id: 'OCR_FAILED', label: 'Read failed' },
] as const

function RowMenu({ row, onDeleted }: { row: ChequeRecord; onDeleted: () => void }) {
  const { open, setOpen, ref } = usePopover()
  const { token, user } = useAuth()
  const [decision, setDecision] = useState<ReviewDecision | null>(null)
  const [final, setFinal] = useState<string | null>(null)
  const [deleting, setDeleting] = useState(false)
  const canDelete = user?.role === 'OPERATOR' && row.uploadedBy === user.username
  const eligible = user?.role === 'REVIEWER' && !!token && row.status === 'OCR_COMPLETED'
  const toggle = () => {
    setOpen((v) => !v)
    if (!open && eligible && token) void getChequeReviewState(token, row.chequeId).then((s) => setFinal(s.kind === 'FINAL' ? (s.caseSummary.outcome === 'APPROVED' ? 'Approved' : s.caseSummary.outcome === 'REJECTED' ? 'Rejected' : 'Review recorded') : null)).catch(() => setFinal(null))
  }
  return (
    <div className="relative inline-block" ref={ref}>
      <button type="button" aria-label={`Actions for ${row.originalFilename}`} aria-expanded={open} onClick={toggle} className="rounded-full p-1.5 text-text-secondary hover:bg-surface-subtle">
        <MoreHorizontal className="h-5 w-5" />
      </button>
      {open && (
        <div className="absolute right-0 top-full z-20 mt-1 w-48 rounded-md border border-border bg-surface p-1.5 text-left shadow-card-hover">
          <Link to={`/cheques/${row.chequeId}`} className="flex w-full items-center gap-2 rounded-sm px-3 py-2 text-sm hover:bg-surface-subtle"><Eye className="h-4 w-4" aria-hidden="true" /> View details</Link>
          {eligible && (final ? (
            <p className="px-3 py-2 text-xs text-text-secondary" data-review-final={final}>{final}: decision is final</p>
          ) : (
            <>
              <button type="button" onClick={() => { setOpen(false); setDecision('APPROVED') }} className="flex w-full items-center gap-2 rounded-sm px-3 py-2 text-sm hover:bg-surface-subtle"><ThumbsUp className="h-4 w-4" aria-hidden="true" /> Approve</button>
              <button type="button" onClick={() => { setOpen(false); setDecision('REJECTED') }} className="flex w-full items-center gap-2 rounded-sm px-3 py-2 text-sm hover:bg-surface-subtle"><ThumbsDown className="h-4 w-4" aria-hidden="true" /> Reject</button>
            </>
          ))}
          {canDelete && <button type="button" onClick={() => { setOpen(false); setDeleting(true) }} className="flex w-full items-center gap-2 rounded-sm px-3 py-2 text-sm text-danger hover:bg-surface-subtle"><Trash2 className="h-4 w-4" aria-hidden="true" /> Delete cheque</button>}
          <button type="button" onClick={() => { setOpen(false); void navigator.clipboard?.writeText(row.chequeId) }} className="flex w-full items-center gap-2 rounded-sm px-3 py-2 text-sm hover:bg-surface-subtle">
            <Copy className="h-4 w-4" aria-hidden="true" /> Copy cheque ID
          </button>
        </div>
      )}
      {deleting && token && <DeleteChequeDialog chequeId={row.chequeId} name={row.originalFilename} token={token} onClose={() => setDeleting(false)} onDeleted={() => { setDeleting(false); onDeleted() }} />}
      {decision && token && user && (
        <DecisionDialog chequeId={row.chequeId} token={token} me={user.username} decision={decision} onClose={() => setDecision(null)} onDone={() => { setDecision(null); setFinal(null) }} />
      )}
    </div>
  )
}

/** The list endpoint returns upload and reading status only, so account, payee and amount are not shown here; they are in the cheque details (behind the existing permissions). */
export function ChequeTable({ rows }: { rows: ChequeRecord[] }) {
  const [gone, setGone] = useState<string[]>([]) // deleted cheques leave the list at once; other users see it on their next request
  rows = rows.filter((r) => !gone.includes(r.chequeId))
  return (
    <div className="relative overflow-x-auto">
      <table className="w-full min-w-[640px] text-sm">
        <thead>
          <tr className="border-b border-border bg-surface-subtle text-left text-xs font-semibold uppercase tracking-wide text-text-secondary">
            <th className="px-4 py-3">Cheque</th><th className="px-4 py-3">Status</th><th className="px-4 py-3">Uploaded by</th><th className="px-4 py-3">Uploaded at</th>
            <th className="px-4 py-3 text-right"><span className="sr-only">Actions</span></th>
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => (
            <tr key={r.chequeId} className="border-b border-border last:border-0 hover:bg-accent-light/50">
              <td className="px-4 py-3.5">
                <Link to={`/cheques/${r.chequeId}`} className="font-medium text-secondary hover:underline">{r.originalFilename}</Link>
                <span className="block font-mono text-[11px] text-text-secondary">{r.chequeId.slice(0, 8)}</span>
              </td>
              <td className="px-4 py-3.5"><Badge status={r.status as 'UPLOADED'} /></td>
              <td className="px-4 py-3.5">{r.uploadedBy}</td>
              <td className="whitespace-nowrap px-4 py-3.5 text-text-secondary">{formatDateTime(r.uploadedAt)}</td>
              <td className="px-4 py-3.5 text-right"><RowMenu row={r} onDeleted={() => setGone((g) => [...g, r.chequeId])} /></td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
