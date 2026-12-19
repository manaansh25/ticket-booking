import { Link } from 'react-router'
import { buttonClass } from '../components/ui/button-styles'

export function NotFoundPage() {
  return (
    <div className="mx-auto w-full max-w-5xl px-4 pt-20 pb-24 sm:px-6">
      <title>Page not found · Berthline</title>
      <p className="font-mono text-sm text-ink-subtle">404</p>
      <h1 className="mt-2 text-[28px] font-semibold tracking-tight">This page does not exist</h1>
      <p className="mt-2 text-[15px] text-ink-muted">The link may be old, or the address may have a typo.</p>
      <Link to="/" className={buttonClass('secondary', 'md', 'mt-8')}>Back to the start</Link>
    </div>
  )
}
