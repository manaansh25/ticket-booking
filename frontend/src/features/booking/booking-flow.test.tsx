import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createQueryClient } from '../../app/query-client'
import { routes } from '../../app/routes'
import { setAccessToken } from '../../lib/api'
import { AuthProvider } from '../auth/AuthProvider'

const user = { id: 7, email: 'asha@example.com', fullName: 'Asha Rao', phone: null, role: 'USER', tatkalVerified: false, createdAt: '2026-12-01T00:00:00Z' }
const json = (status: number, body: unknown) => Promise.resolve(new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } }))

const journey = {
  runId: 5, trainNumber: '12951', trainName: 'Mumbai Rajdhani', trainStartDate: '2026-12-12', runStatus: 'OPEN',
  from: { code: 'NDLS', name: 'New Delhi' }, to: { code: 'BCT', name: 'Mumbai Central' },
  departure: '2026-12-12T16:30:00', arrival: '2026-12-13T08:15:00', fromSeq: 1, toSeq: 5,
}
const availability = { journey, quota: 'GENERAL', classes: [{ travelClass: '3A', status: 'AVAILABLE', available: 40, racAvailable: 0, capacity: 64, waitlisted: 0 }] }
const booking = {
  ref: '6f2c1a52-0a4e-4b7e-9d0a-7a8f9c1d2e3f', pnr: '4829173650', status: 'CONFIRMED', holdExpiresAt: null, holdActive: false,
  train: { number: '12951', name: 'Mumbai Rajdhani' }, from: journey.from, to: journey.to,
  departure: journey.departure, arrival: journey.arrival, journeyDate: '2026-12-12', travelClass: '3A', quota: 'GENERAL', allocationMode: 'AUTO',
  passengers: [
    { ordinal: 1, name: 'Asha Rao', age: 31, gender: 'F', berthPreference: null, bookedStatus: 'CNF', status: 'CNF', coachCode: 'B2', seatNo: 14, berthType: 'LB', racNo: null, wlNo: null, waitlistPosition: null, fare: 1800 },
    { ordinal: 2, name: 'Ravi Rao', age: 34, gender: 'M', berthPreference: null, bookedStatus: 'CNF', status: 'CNF', coachCode: 'B2', seatNo: 15, berthType: 'MB', racNo: null, wlNo: null, waitlistPosition: null, fare: 1800 },
  ],
  fareTotal: 3600, fare: {}, createdAt: '2026-12-10T08:00:00Z', confirmedAt: '2026-12-10T08:02:00Z', cancelledAt: null, history: [], cancellations: [],
}

const fetchMock = vi.fn<typeof fetch>()

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(
    <QueryClientProvider client={createQueryClient()}>
      <AuthProvider><RouterProvider router={router} /></AuthProvider>
    </QueryClientProvider>,
  )
  return router
}

function signedIn(extra: (url: string, init?: RequestInit) => Promise<Response> | undefined) {
  fetchMock.mockImplementation((input, init) => {
    const url = String(input)
    if (url === '/api/v1/auth/refresh') return json(200, { accessToken: 't', tokenType: 'Bearer', expiresInSeconds: 900, user })
    if (url === '/api/v1/notifications/unread-count') return json(200, { unread: 0 })
    return extra(url, init) ?? json(404, { code: 'NOT_FOUND', detail: 'nope' })
  })
}

describe('booking flow', () => {
  beforeEach(() => {
    setAccessToken(null)
    vi.stubGlobal('fetch', fetchMock)
    fetchMock.mockReset()
  })

  it('holds seats with one idempotency key per request and opens the booking', async () => {
    let posted: { body: Record<string, unknown>; key: string | null } | null = null
    signedIn((url, init) => {
      if (url.startsWith('/api/v1/availability')) return json(200, availability)
      if (url === '/api/v1/bookings' && init?.method === 'POST') {
        posted = { body: JSON.parse(String(init.body)), key: new Headers(init.headers).get('Idempotency-Key') }
        return json(201, { ...booking, status: 'LOCKED', pnr: null, holdActive: true })
      }
      if (url.startsWith('/api/v1/bookings/')) return json(200, { ...booking, status: 'LOCKED', pnr: null, holdActive: true, holdExpiresAt: new Date(Date.now() + 300_000).toISOString() })
      if (url.endsWith('/payments')) return json(200, { bookingRef: booking.ref, payments: [], refunds: [] })
      return undefined
    })
    const router = renderAt('/book?train=12951&from=NDLS&to=BCT&date=2026-12-12&class=3A&quota=GENERAL')

    await userEvent.click(await screen.findByRole('button', { name: 'Hold seats and continue' }))
    // Nothing is sent while the passenger is incomplete.
    expect(await screen.findByText('Enter the name.')).toBeInTheDocument()
    expect(posted).toBeNull()

    await userEvent.type(screen.getByLabelText('Name'), 'Asha Rao')
    await userEvent.type(screen.getByLabelText('Age'), '31')
    await userEvent.click(screen.getByRole('button', { name: 'Hold seats and continue' }))

    expect(await screen.findByText('Seats held', {}, { timeout: 3000 })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe(`/bookings/${booking.ref}`)
    expect(posted!.key).toMatch(/^[0-9a-f-]{36}$/)
    expect(posted!.body).toMatchObject({ train: '12951', from: 'NDLS', to: 'BCT', travelClass: '3A', allocationMode: 'AUTO', passengers: [{ name: 'Asha Rao', age: 31, gender: 'M' }] })
  })

  it('cancels only the passengers that were ticked, after a confirmation', async () => {
    let sent: { passengers: number[] } | null = null
    signedIn((url, init) => {
      if (url === `/api/v1/bookings/${booking.ref}`) return json(200, booking)
      if (url === `/api/v1/bookings/${booking.ref}/cancellations` && init?.method === 'POST') {
        sent = JSON.parse(String(init.body))
        return json(201, {})
      }
      if (url.endsWith('/payments')) return json(200, { bookingRef: booking.ref, payments: [], refunds: [] })
      return undefined
    })
    renderAt(`/bookings/${booking.ref}`)

    expect(await screen.findByText('4829173650')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('checkbox', { name: /Ravi Rao/ }))
    await userEvent.click(screen.getByRole('button', { name: /Cancel 1 selected/ }))
    // A confirmation comes first; nothing has been sent yet.
    expect(sent).toBeNull()
    const warning = screen.getByText(/This cannot be undone/)
    await userEvent.click(within(warning.parentElement!).getByRole('button', { name: 'Yes, cancel' }))

    await vi.waitFor(() => expect(sent).toEqual({ passengers: [2] }))
  })

  it('rejects a malformed PNR without calling the server', async () => {
    signedIn(() => undefined)
    renderAt('/pnr?pnr=0123')
    expect(await screen.findByText(/10 digits/)).toBeInTheDocument()
    expect(fetchMock.mock.calls.some(([u]) => String(u).includes('/pnr/'))).toBe(false)
  })

  it('shows the simulated checkout and offers a way back to the booking once settled', async () => {
    let settled = false
    fetchMock.mockImplementation((input, init) => {
      const url = String(input)
      if (url.endsWith('/outcome') && init?.method === 'POST') { settled = true; return json(200, {}) }
      if (url.includes('/sim-gateway/sessions/')) return json(200, { sessionId: 's1', merchantRef: booking.ref, amount: 3600, currency: 'INR', status: settled ? 'SUCCESS' : 'CREATED' })
      return json(401, {})
    })
    renderAt('/pay/5d9c9a3c-1111-4222-8333-444455556666')
    expect(await screen.findByText(/simulated payment page/)).toBeInTheDocument()
    await userEvent.click(await screen.findByRole('button', { name: 'Pay successfully' }))
    expect(await screen.findByText('The bank approved the payment.')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Back to your booking' })).toHaveAttribute('href', `/bookings/${booking.ref}`)
  })
})
