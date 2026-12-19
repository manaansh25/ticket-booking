import type { ReactNode } from 'react'

type Tone = 'error' | 'success' | 'info'

// The thick left rule carries the tone, so the message reads correctly even in greyscale print.
const tones: Record<Tone, string> = {
  error: 'border-danger/30 border-l-danger bg-danger-soft text-danger',
  success: 'border-success/30 border-l-success bg-success-soft text-success',
  info: 'border-line border-l-ink-subtle bg-surface text-ink-muted',
}

/** An inline message. Errors are announced to screen readers immediately. */
export function Notice({ tone = 'info', children }: { tone?: Tone; children: ReactNode }) {
  return (
    <div role={tone === 'error' ? 'alert' : 'status'} className={`border border-l-[3px] px-3.5 py-2.5 text-sm ${tones[tone]}`}>
      {children}
    </div>
  )
}
