import type { ReactNode } from 'react'

/** Narrow single column: one task, nothing competing with the form. */
export function AuthPageLayout({ title, intro, children, footer }: {
  title: string
  intro: string
  children: ReactNode
  footer: ReactNode
}) {
  return (
    <div className="mx-auto w-full max-w-[420px] px-4 pt-12 pb-20 sm:pt-20">
      <title>{`${title} · Berthline`}</title>
      <h1 className="text-[28px] leading-tight font-semibold tracking-tight">{title}</h1>
      <p className="mt-2 text-[15px] text-ink-muted">{intro}</p>
      <div className="mt-8 border border-line bg-surface p-6 sm:p-7">{children}</div>
      <p className="mt-6 text-sm text-ink-muted">{footer}</p>
    </div>
  )
}
