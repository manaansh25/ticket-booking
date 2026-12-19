import { Navigate, Outlet, useLocation, useSearchParams } from 'react-router'
import { safeNext, useAuth } from './auth-context'

function RestoringSession() {
  return (
    <p role="status" className="py-24 text-center text-sm text-ink-muted">
      Loading your session…
    </p>
  )
}

/** Pages that need a signed-in user. Others are sent to sign in, then brought back. */
export function RequireAuth() {
  const { status } = useAuth()
  const location = useLocation()
  if (status === 'loading') {
    return <RestoringSession />
  }
  if (status === 'anonymous') {
    const next = encodeURIComponent(location.pathname + location.search)
    return <Navigate to={`/login?next=${next}`} replace />
  }
  return <Outlet />
}

/** Sign-in and sign-up pages make no sense when already signed in. */
export function GuestOnly() {
  const { status } = useAuth()
  const [params] = useSearchParams()
  if (status === 'loading') {
    return <RestoringSession />
  }
  if (status === 'authenticated') {
    return <Navigate to={safeNext(params.get('next'))} replace />
  }
  return <Outlet />
}
