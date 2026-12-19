import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { Button } from '../../components/ui/Button'
import { Notice } from '../../components/ui/Notice'
import { StatusBadge } from '../../components/ui/StatusBadge'
import { api, ApiError, downloadFile, newIdempotencyKey } from '../../lib/api'
import { formatDateTime, formatLocalDateTime, formatMoney } from '../../lib/format'
import { classNames, placeLabel } from '../../lib/labels'
import type { Booking, Payment, PaymentHistory } from '../../lib/types'
import { useCountdown } from './useHoldCountdown'

export function BookingPage() {
  const { ref = '' } = useParams()
  const client = useQueryClient()

  const booking = useQuery({
    queryKey: ['booking', ref],
    queryFn: () => api<Booking>(`/bookings/${ref}`),
    // While payment is being settled, keep looking: the gateway tells the server, not this page.
    refetchInterval: (q) => (q.state.data && (q.state.data.status === 'PAYMENT_PENDING' || (q.state.data.status === 'LOCKED' && q.state.data.holdActive)) ? 3000 : false),
    retry: false,
  })

  if (booking.isPending) return <p role="status" className="py-24 text-center text-sm text-ink-muted">Loading booking…</p>
  if (booking.isError) {
    return (
      <div className="mx-auto max-w-3xl px-4 py-10">
        <Notice tone="error">{booking.error instanceof ApiError ? booking.error.message : 'Could not load this booking.'}</Notice>
        <p className="mt-4"><Link to="/bookings" className="text-brand underline underline-offset-4">Your bookings</Link></p>
      </div>
    )
  }
  const b = booking.data
  const refresh = () => client.invalidateQueries({ queryKey: ['booking', ref] })
  const confirmedLike = b.status === 'CONFIRMED' || b.status === 'PARTIALLY_CANCELLED'

  return (
    <div className="mx-auto w-full max-w-3xl px-4 py-8 sm:px-6">
      <title>{b.pnr ? `PNR ${b.pnr}` : 'Booking'} · Berthline</title>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold"><span className="font-mono text-base text-ink-muted">{b.train.number}</span> {b.train.name}</h1>
          <p className="mt-1 text-sm text-ink-muted">{b.from.name} ({b.from.code}) to {b.to.name} ({b.to.code})</p>
          <p className="text-sm text-ink-muted">Departs {formatLocalDateTime(b.departure)} · arrives {formatLocalDateTime(b.arrival)}</p>
          <p className="text-sm text-ink-muted">{classNames[b.travelClass]} · {b.quota === 'TATKAL' ? 'Tatkal' : 'General'}</p>
        </div>
        <div className="text-right">
          <StatusBadge status={b.status} />
          {b.pnr && <p className="mt-2 text-xs text-ink-subtle">PNR</p>}
          {b.pnr && <p className="tabular font-mono text-lg font-semibold tracking-wider">{b.pnr}</p>}
        </div>
      </div>

      {(b.status === 'LOCKED' || b.status === 'PAYMENT_PENDING') && <HoldPanel b={b} onChanged={refresh} />}
      {b.status === 'PAYMENT_FAILED' && <div className="mt-5"><Notice tone="error">The payment did not go through, so the seats were released. Nothing was charged. You can search again and start a new booking.</Notice></div>}
      {b.status === 'EXPIRED' && <div className="mt-5"><Notice>The hold ran out (or was released) before payment, so the seats were given back.</Notice></div>}

      <section aria-labelledby="pax" className="mt-8">
        <h2 id="pax" className="text-sm font-semibold tracking-wide text-ink-muted uppercase">Passengers</h2>
        <div className="mt-3 overflow-x-auto border border-line bg-surface">
          <table className="w-full text-left text-sm">
            <thead className="border-b border-line text-[13px] text-ink-muted">
              <tr><th className="px-3 py-2 font-medium">#</th><th className="px-3 py-2 font-medium">Name</th><th className="px-3 py-2 font-medium">Age / sex</th><th className="px-3 py-2 font-medium">Booked</th><th className="px-3 py-2 font-medium">Now</th><th className="px-3 py-2 text-right font-medium">Fare</th></tr>
            </thead>
            <tbody>
              {b.passengers.map((p) => (
                <tr key={p.ordinal} className="border-b border-line last:border-0">
                  <td className="tabular px-3 py-2">{p.ordinal}</td>
                  <td className="px-3 py-2">{p.name}</td>
                  <td className="px-3 py-2">{p.age} / {p.gender}</td>
                  <td className="px-3 py-2">{p.bookedStatus}</td>
                  <td className="px-3 py-2 font-medium">{placeLabel(p)}</td>
                  <td className="tabular px-3 py-2 text-right">{formatMoney(p.fare)}</td>
                </tr>
              ))}
            </tbody>
            <tfoot><tr><td colSpan={5} className="px-3 py-2 text-right font-medium">Total</td><td className="tabular px-3 py-2 text-right font-semibold">{formatMoney(b.fareTotal)}</td></tr></tfoot>
          </table>
        </div>
      </section>

      {confirmedLike && <TicketAndCancel b={b} onChanged={refresh} />}
      <Money b={b} />

      <section aria-labelledby="hist" className="mt-8">
        <h2 id="hist" className="text-sm font-semibold tracking-wide text-ink-muted uppercase">History</h2>
        <ol className="mt-3 space-y-1 text-sm">
          {b.history.map((h, i) => (
            <li key={i} className="text-ink-muted"><span className="tabular text-ink">{formatDateTime(h.at)}</span> · {h.to.replace('_', ' ').toLowerCase()}{h.reason ? ` (${h.reason.toLowerCase().replace(/_/g, ' ')})` : ''}</li>
          ))}
        </ol>
      </section>
    </div>
  )
}

function HoldPanel({ b, onChanged }: { b: Booking; onChanged: () => void }) {
  const navigate = useNavigate()
  const left = useCountdown(b.holdExpiresAt)
  const payKey = useState(newIdempotencyKey)[0]
  const pay = useMutation({
    mutationFn: () => api<Payment>(`/bookings/${b.ref}/payments`, { method: 'POST', headers: { 'Idempotency-Key': payKey } }),
    onSuccess: (payment) => payment.checkoutPath && navigate(payment.checkoutPath),
  })
  const release = useMutation({ mutationFn: () => api<Booking>(`/bookings/${b.ref}/hold`, { method: 'DELETE' }), onSuccess: onChanged })

  const active = b.holdActive && (left === null || left > 0)
  const mmss = left === null ? '' : `${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')}`
  const error = (pay.error ?? release.error) instanceof ApiError ? (pay.error ?? release.error)!.message : null

  return (
    <section className="mt-6 border border-hold/40 bg-hold-soft p-4" aria-live="polite">
      {active ? (
        <>
          <p className="font-medium text-hold">
            {b.status === 'PAYMENT_PENDING' ? 'Waiting for the bank to confirm your payment.' : 'Your seats are held.'}
            {left !== null && <> Time left: <span className="tabular font-mono">{mmss}</span></>}
          </p>
          <div className="mt-3 flex flex-wrap gap-3">
            <Button onClick={() => pay.mutate()} pending={pay.isPending}>{b.status === 'PAYMENT_PENDING' ? 'Go to payment page' : `Pay ${formatMoney(b.fareTotal)}`}</Button>
            {b.status === 'LOCKED' && <Button variant="secondary" onClick={() => release.mutate()} pending={release.isPending}>Release seats</Button>}
          </div>
        </>
      ) : (
        <p className="font-medium text-hold">The hold has run out. This page will update shortly.</p>
      )}
      {error && <div className="mt-3"><Notice tone="error">{error}</Notice></div>}
    </section>
  )
}

function TicketAndCancel({ b, onChanged }: { b: Booking; onChanged: () => void }) {
  const client = useQueryClient()
  const live = b.passengers.filter((p) => p.status !== 'CAN')
  const [chosen, setChosen] = useState<number[]>([])
  const [confirming, setConfirming] = useState(false)
  const [key, setKey] = useState(newIdempotencyKey)
  const [downloadError, setDownloadError] = useState<string | null>(null)

  const cancel = useMutation({
    mutationFn: () => api('/bookings/' + b.ref + '/cancellations', { method: 'POST', body: { passengers: chosen }, headers: { 'Idempotency-Key': key } }),
    onSuccess: () => {
      setConfirming(false)
      setChosen([])
      setKey(newIdempotencyKey())
      onChanged()
      void client.invalidateQueries({ queryKey: ['refunds', b.ref] })
      void client.invalidateQueries({ queryKey: ['notifications'] })
    },
  })

  const toggle = (n: number) => setChosen((c) => (c.includes(n) ? c.filter((x) => x !== n) : [...c, n]))

  return (
    <section aria-labelledby="actions" className="mt-8">
      <h2 id="actions" className="text-sm font-semibold tracking-wide text-ink-muted uppercase">Ticket and cancellation</h2>
      <div className="mt-3 flex flex-wrap items-center gap-3">
        <Button variant="secondary" onClick={async () => { setDownloadError(null); try { await downloadFile(`/bookings/${b.ref}/ticket.pdf`, 'berthline-ticket.pdf') } catch (e) { setDownloadError(e instanceof ApiError ? e.message : 'Download failed.') } }}>
          Download ticket (PDF)
        </Button>
        <span className="text-[13px] text-ink-subtle">The ticket is a simulation, not a travel document.</span>
      </div>
      {downloadError && <div className="mt-3"><Notice tone="error">{downloadError}</Notice></div>}

      {live.length > 0 && (
        <div className="mt-5 border border-line bg-surface p-4">
          <p className="text-sm font-medium">Cancel passengers</p>
          <p className="mt-1 text-[13px] text-ink-subtle">
            Charges depend on how close departure is and on the class; the amount refunded is shown after you cancel. Cancelled places go to waiting passengers.
          </p>
          <ul className="mt-3 space-y-1.5">
            {live.map((p) => (
              <li key={p.ordinal}>
                <label className="flex items-center gap-2 text-sm">
                  <input type="checkbox" checked={chosen.includes(p.ordinal)} onChange={() => { toggle(p.ordinal); setConfirming(false) }} />
                  {p.ordinal}. {p.name} <span className="text-ink-subtle">({placeLabel(p)})</span>
                </label>
              </li>
            ))}
          </ul>
          {!confirming ? (
            <Button variant="secondary" className="mt-3" disabled={chosen.length === 0} onClick={() => setConfirming(true)}>
              Cancel {chosen.length === live.length && chosen.length > 0 ? 'the whole ticket' : `${chosen.length || ''} selected`.trim()}
            </Button>
          ) : (
            <div className="mt-3 border border-danger/30 bg-danger-soft p-3">
              <p className="text-sm font-medium text-danger">Cancel {chosen.length} passenger{chosen.length > 1 ? 's' : ''}? This cannot be undone and a cancellation charge applies.</p>
              <div className="mt-3 flex gap-3">
                <Button onClick={() => cancel.mutate()} pending={cancel.isPending} className="bg-danger hover:bg-danger">Yes, cancel</Button>
                <Button variant="secondary" onClick={() => setConfirming(false)}>Keep my seats</Button>
              </div>
            </div>
          )}
          {cancel.error instanceof ApiError && <div className="mt-3"><Notice tone="error">{cancel.error.message}</Notice></div>}
        </div>
      )}

      {b.cancellations.map((c) => (
        <div key={c.ref} className="mt-4 border border-line bg-surface p-4 text-sm">
          <p className="font-medium">Cancelled {formatDateTime(c.at)} · {Number(c.hoursBeforeDeparture).toFixed(1)} h before departure</p>
          <p className="mt-1 text-ink-muted">Fare {formatMoney(c.fare)} − charge {formatMoney(c.charge)} = <span className="font-medium text-ink">refund {formatMoney(c.refund)}</span></p>
          <ul className="mt-2 text-[13px] text-ink-subtle">
            {c.passengers.map((p) => <li key={p.ordinal}>Passenger {p.ordinal} ({p.statusBefore}): charge {formatMoney(p.charge)}, refund {formatMoney(p.refund)} · {p.rule.toLowerCase().replace(/_/g, ' ')}</li>)}
          </ul>
        </div>
      ))}
    </section>
  )
}

function Money({ b }: { b: Booking }) {
  const history = useQuery({ queryKey: ['payments', b.ref, b.status], queryFn: () => api<PaymentHistory>(`/bookings/${b.ref}/payments`) })
  const data = history.data
  if (!data || (data.payments.length === 0 && data.refunds.length === 0)) return null
  return (
    <section aria-labelledby="money" className="mt-8">
      <h2 id="money" className="text-sm font-semibold tracking-wide text-ink-muted uppercase">Payments and refunds</h2>
      <ul className="mt-3 space-y-1 text-sm">
        {data.payments.map((p) => <li key={p.paymentRef}>Payment {formatMoney(p.amount)} · <span className="font-medium">{p.status.toLowerCase()}</span> · {formatDateTime(p.createdAt)}</li>)}
        {data.refunds.map((r) => <li key={r.refundRef}>Refund {formatMoney(r.amount)} · <span className="font-medium">{r.status.toLowerCase()}</span> · {r.reason.toLowerCase().replace(/_/g, ' ')}</li>)}
      </ul>
      <p className="mt-2 text-[13px] text-ink-subtle">All money here is simulated.</p>
    </section>
  )
}
