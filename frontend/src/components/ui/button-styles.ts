export type ButtonVariant = 'primary' | 'secondary' | 'quiet'
export type ButtonSize = 'md' | 'sm'

const base =
  'inline-flex items-center justify-center gap-2 rounded-[var(--radius-control)] font-medium ' +
  'transition-colors disabled:cursor-not-allowed disabled:opacity-60'

const sizes: Record<ButtonSize, string> = {
  md: 'h-10 px-4 text-sm',
  sm: 'h-8 px-3 text-[13px]', // header and dense toolbars
}

const variants: Record<ButtonVariant, string> = {
  primary: 'bg-brand text-white hover:bg-brand-hover',
  secondary: 'border border-line-strong bg-surface text-ink hover:bg-paper',
  quiet: 'text-ink-muted hover:text-ink underline-offset-4 hover:underline',
}

/** Shared by <Button> and links that look like buttons. */
export function buttonClass(variant: ButtonVariant = 'primary', size: ButtonSize = 'md', extra = ''): string {
  const padding = variant === 'quiet' ? (size === 'sm' ? 'px-2' : 'px-2.5') : ''
  return `${base} ${sizes[size]} ${variants[variant]} ${padding} ${extra}`.replace(/\s+/g, ' ').trim()
}
