// Fast client-side feedback only. The backend re-validates the real file bytes and is the authority.
export const MAX_UPLOAD_BYTES = 10 * 1024 * 1024
export const ACCEPTED_EXTENSIONS = ['.jpg', '.jpeg', '.png', '.pdf']
export const ACCEPT_ATTR = 'image/jpeg,image/png,application/pdf,.jpg,.jpeg,.png,.pdf'
const ACCEPTED_TYPES = ['image/jpeg', 'image/png', 'application/pdf']

export function validateFile(file: File): string | null {
  const name = file.name.toLowerCase()
  const typeOk = ACCEPTED_TYPES.includes(file.type) || (file.type === '' && ACCEPTED_EXTENSIONS.some((e) => name.endsWith(e)))
  const extOk = ACCEPTED_EXTENSIONS.some((e) => name.endsWith(e))
  if (!typeOk || !extOk) return 'Only JPEG, PNG and PDF files are accepted.'
  if (file.size === 0) return 'The file is empty.'
  if (file.size > MAX_UPLOAD_BYTES) return 'The file exceeds the 10 MB limit.'
  return null
}

export function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}
