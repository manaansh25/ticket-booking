import { Link, NavLink, Outlet, useNavigate } from 'react-router'
import { buttonClass } from '../components/ui/button-styles'
import { useAuth } from '../features/auth/auth-context'
import { useUnreadCount } from '../features/notifications/useNotifications'

export function AppLayout() {
  return (
    <div className="flex min-h-dvh flex-col">
      <a href="#main" className="sr-only focus:not-sr-only focus:absolute focus:top-2 focus:left-2 focus:bg-surface focus:px-3 focus:py-2">
        Skip to content
      </a>
      <Header />
      <main id="main" className="flex-1">
        <Outlet />
      </main>
      <Footer />
    </div>
  )
}

function Header() {
  return (
    <header className="border-b border-line bg-surface">
      <div className="mx-auto flex h-14 w-full max-w-5xl items-center justify-between gap-4 px-4 sm:px-6">
        <Link to="/" className="flex items-baseline gap-2.5">
          <span className="text-[17px] font-semibold tracking-tight">Berthline</span>
          <span className="hidden font-mono text-[11px] tracking-wide text-ink-subtle uppercase sm:inline">
            Reservation simulator
          </span>
        </Link>
        <AccountNav />
      </div>
    </header>
  )
}

function AccountNav() {
  const { status, user, logout } = useAuth()
  const unread = useUnreadCount().data?.unread ?? 0
  const navigate = useNavigate()

  if (status === 'loading') {
    return null
  }
  if (status === 'anonymous' || !user) {
    return (
      <nav aria-label="Account" className="flex items-center gap-1">
        <NavLink to="/pnr" className={buttonClass('quiet', 'sm')}>PNR status</NavLink>
        <NavLink to="/login" className={buttonClass('quiet', 'sm')}>Sign in</NavLink>
        <NavLink to="/register" className={buttonClass('secondary', 'sm')}>Create account</NavLink>
      </nav>
    )
  }
  return (
    <nav aria-label="Account" className="flex items-center gap-1">
      <NavLink to="/pnr" className={buttonClass('quiet', 'sm')}>PNR status</NavLink>
      <NavLink to="/bookings" className={buttonClass('quiet', 'sm')}>Bookings</NavLink>
      <NavLink to="/notifications" className={buttonClass('quiet', 'sm')} aria-label={unread ? `Notifications, ${unread} unread` : 'Notifications'}>
        Notifications{unread > 0 && <span aria-hidden="true" className="tabular ml-1 bg-brand px-1.5 text-[11px] text-white">{unread}</span>}
      </NavLink>
      <NavLink
        to="/account"
        className={({ isActive }) => buttonClass('quiet', 'sm', isActive ? 'text-ink' : '')}
      >
        <span className="max-w-[12rem] truncate">{user.fullName.split(' ')[0]}</span>
      </NavLink>
      <button
        type="button"
        className={buttonClass('quiet', 'sm')}
        onClick={async () => {
          await logout()
          navigate('/', { replace: true })
        }}
      >
        Sign out
      </button>
    </nav>
  )
}

function Footer() {
  return (
    <footer className="border-t border-line">
      <div className="mx-auto w-full max-w-5xl px-4 py-6 text-[13px] leading-relaxed text-ink-muted sm:px-6">
        <p>
          Berthline is a reservation simulator built for learning and demonstration. It is not affiliated with
          Indian Railways or IRCTC, and nothing booked here is a valid ticket.
        </p>
        <p className="mt-1">All times are shown in Indian Standard Time.</p>
      </div>
    </footer>
  )
}
