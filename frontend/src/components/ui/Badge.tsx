// UPLOADED is a lifecycle state, not a decision, so it uses the neutral blue tint instead of a semantic status color.
// OCR_* are processing states of the reading step, not decisions: only the backend decides (later milestones).
export type DecisionStatus = 'UPLOADED' | 'OCR_PROCESSING' | 'OCR_COMPLETED' | 'OCR_FAILED' | 'APPROVED' | 'MANUAL_REVIEW' | 'REJECTED'

const statusClasses: Record<DecisionStatus, string> = {
  UPLOADED: 'bg-accent-light text-secondary',
  OCR_PROCESSING: 'bg-accent-light text-secondary',
  OCR_COMPLETED: 'bg-accent-light text-secondary',
  OCR_FAILED: 'bg-danger-bg text-danger',
  APPROVED: 'bg-success-bg text-success',
  MANUAL_REVIEW: 'bg-warning-bg text-warning',
  REJECTED: 'bg-danger-bg text-danger',
}

const statusLabels: Record<DecisionStatus, string> = {
  UPLOADED: 'Uploaded',
  OCR_PROCESSING: 'Reading…',
  OCR_COMPLETED: 'Read',
  OCR_FAILED: 'Read failed',
  APPROVED: 'Approved',
  MANUAL_REVIEW: 'Manual Review',
  REJECTED: 'Rejected',
}

interface BadgeProps {
  status: DecisionStatus
}

export function Badge({ status }: BadgeProps) {
  return (
    <span
      className={`inline-flex items-center gap-1.5 rounded-pill px-2.5 py-1 text-xs font-medium ${statusClasses[status]}`}
    >
      <span className="h-1.5 w-1.5 rounded-full bg-current" aria-hidden="true" />
      {statusLabels[status]}
    </span>
  )
}
