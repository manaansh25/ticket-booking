import { useId, type InputHTMLAttributes, type Ref } from 'react'

type TextFieldProps = InputHTMLAttributes<HTMLInputElement> & {
  label: string
  hint?: string
  error?: string
  ref?: Ref<HTMLInputElement>
}

/** Label above, then a hint; when the value is invalid the error takes the hint's place. */
export function TextField({ label, hint, error, className = '', ...input }: TextFieldProps) {
  const id = useId()
  const showHint = Boolean(hint) && !error
  const hintId = showHint ? `${id}-hint` : undefined
  const errorId = error ? `${id}-error` : undefined

  return (
    <div className={className}>
      <label htmlFor={id} className="block text-sm font-medium text-ink">
        {label}
      </label>
      <input
        id={id}
        {...input}
        aria-invalid={error ? true : undefined}
        aria-describedby={[hintId, errorId].filter(Boolean).join(' ') || undefined}
        className={
          'mt-1.5 block h-10 w-full rounded-[var(--radius-control)] border bg-surface px-3 text-[15px] text-ink ' +
          'placeholder:text-ink-subtle read-only:bg-paper read-only:text-ink-muted ' +
          (error ? 'border-danger' : 'border-line-strong hover:border-ink-muted')
        }
      />
      {showHint && (
        <p id={hintId} className="mt-1.5 text-[13px] text-ink-subtle">
          {hint}
        </p>
      )}
      {error && (
        <p id={errorId} className="mt-1.5 text-[13px] font-medium text-danger">
          {error}
        </p>
      )}
    </div>
  )
}
