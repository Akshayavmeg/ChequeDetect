import { useRef, useState } from 'react'
import { UploadCloud } from 'lucide-react'
import { ACCEPT_ATTR } from '../../lib/uploadValidation'

interface FileDropzoneProps {
  onFile: (file: File) => void
  disabled?: boolean
}

export function FileDropzone({ onFile, disabled = false }: FileDropzoneProps) {
  const inputRef = useRef<HTMLInputElement>(null)
  const [dragging, setDragging] = useState(false)

  function pick(files: FileList | null) {
    const file = files?.[0]
    if (file) onFile(file)
    if (inputRef.current) inputRef.current.value = '' // allow re-selecting the same file
  }

  return (
    <div
      onDragOver={(e) => {
        e.preventDefault()
        if (!disabled) setDragging(true)
      }}
      onDragLeave={() => setDragging(false)}
      onDrop={(e) => {
        e.preventDefault()
        setDragging(false)
        if (!disabled) pick(e.dataTransfer.files)
      }}
      className={`flex flex-col items-center justify-center gap-3 rounded-md border border-dashed px-6 py-12 text-center transition-colors duration-150 ${
        dragging ? 'border-secondary bg-accent-light' : 'border-border-strong bg-surface-subtle'
      } ${disabled ? 'opacity-50' : ''}`}
    >
      <UploadCloud className="h-8 w-8 text-secondary" aria-hidden="true" />
      <p className="text-sm font-medium text-text-primary">Drag and drop a cheque here, or</p>
      <button
        type="button"
        disabled={disabled}
        onClick={() => inputRef.current?.click()}
        className="rounded-sm border border-secondary bg-transparent px-4 py-2.5 text-sm font-semibold text-secondary transition-colors duration-150 ease-out hover:bg-accent-light disabled:cursor-not-allowed"
      >
        Choose file
      </button>
      <p className="text-xs text-text-secondary">JPEG, PNG or PDF, up to 10 MB</p>
      <input
        ref={inputRef}
        type="file"
        accept={ACCEPT_ATTR}
        aria-label="Cheque file"
        className="hidden"
        disabled={disabled}
        onChange={(e) => pick(e.target.files)}
      />
    </div>
  )
}
