import { type InputHTMLAttributes, forwardRef } from 'react'

interface InputProps extends InputHTMLAttributes<HTMLInputElement> {
  invalid?: boolean
}

export const Input = forwardRef<HTMLInputElement, InputProps>(
  ({ invalid = false, className = '', ...rest }, ref) => {
    return (
      <input
        ref={ref}
        className={`w-full rounded-sm border bg-surface px-3 py-2.5 text-sm text-text-primary placeholder:text-text-secondary focus:outline-none focus:ring-2 focus:ring-accent-light ${
          invalid ? 'border-danger' : 'border-border focus:border-secondary'
        } ${className}`}
        {...rest}
      />
    )
  },
)

Input.displayName = 'Input'
