import { Link } from 'react-router'
import { buttonClass } from '../../components/ui/button-styles'
import { Notice } from '../../components/ui/Notice'
import { useAuth } from '../auth/auth-context'
import { SearchForm } from '../search/SearchForm'

const steps = [
  {
    title: 'Search between two stations',
    text: 'Pick a date and see every train that stops at both, with departure, arrival and journey time.',
  },
  {
    title: 'Check availability for your stretch',
    text: 'Seats are counted for the part of the route you travel, so a berth freed at an earlier station can be yours.',
  },
  {
    title: 'Choose your berth on the coach map',
    text: 'Select lower, side or upper berths yourself, or let the system allocate them. Your choice is held for five minutes.',
  },
  {
    title: 'Pay and keep your ticket',
    text: 'Complete payment in a simulated gateway, then download a PDF ticket with your PNR.',
  },
]

export function HomePage() {
  const { status } = useAuth()

  return (
    <div className="mx-auto w-full max-w-5xl px-4 pt-14 pb-20 sm:px-6 sm:pt-20">
      <title>Berthline · Railway reservation simulator</title>
      <div className="max-w-2xl">
        <h1 className="text-[34px] leading-[1.15] font-semibold tracking-tight sm:text-[42px]">
          Choose the exact berth you travel in.
        </h1>
        <p className="mt-4 text-[17px] leading-relaxed text-ink-muted">
          Berthline is a train reservation simulator modelled on Indian Railways. It shows each coach as it is laid
          out, so you can see which seats are free for your journey and pick the one you want.
        </p>
        <div className="mt-8 max-w-4xl"><SearchForm /></div>
        {/* Fixed height, so the page does not jump when the saved session finishes loading. */}
        <div className="mt-8 flex min-h-10 flex-wrap gap-3">
          {status === 'loading' ? null : status === 'authenticated' ? (
            <Link to="/bookings" className={buttonClass('secondary')}>Your bookings</Link>
          ) : (
            <>
              <Link to="/register" className={buttonClass('primary')}>Create an account</Link>
              <Link to="/login" className={buttonClass('secondary')}>Sign in</Link>
            </>
          )}
        </div>
      </div>

      <section aria-labelledby="how-it-works" className="mt-16 border-t border-line pt-10">
        <h2 id="how-it-works" className="text-sm font-semibold tracking-wide text-ink-muted uppercase">
          How a booking works
        </h2>
        <ol className="mt-6 grid gap-x-10 gap-y-8 sm:grid-cols-2">
          {steps.map((step, index) => (
            <li key={step.title} className="flex gap-4">
              <span aria-hidden="true" className="tabular pt-0.5 font-mono text-sm text-brand">
                {String(index + 1).padStart(2, '0')}
              </span>
              <div>
                <h3 className="font-medium">{step.title}</h3>
                <p className="mt-1 text-[15px] leading-relaxed text-ink-muted">{step.text}</p>
              </div>
            </li>
          ))}
        </ol>
        <div className="mt-10 max-w-2xl">
          <Notice>
            Everything here is a simulation: trains, fares, payments and tickets. Timetables come from public data
            and some distances and running days are estimates, which the search results mark.
          </Notice>
        </div>
      </section>
    </div>
  )
}
