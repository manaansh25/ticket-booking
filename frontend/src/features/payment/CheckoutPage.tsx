import { useMutation, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { Button } from '../../components/ui/Button'
import { Notice } from '../../components/ui/Notice'
import { api, ApiError } from '../../lib/api'
import { formatMoney } from '../../lib/format'
import type { Checkout } from '../../lib/types'

type Outcome = 'SUCCESS' | 'FAILURE' | 'PENDING' | 'TIMEOUT'

const outcomes: { value: Outcome; label: string; hint: string; variant: 'primary' | 'secondary' }[] = [
  { value: 'SUCCESS', label: 'Pay successfully', hint: 'The bank approves.', variant: 'primary' },
  { value: 'FAILURE', label: 'Decline the payment', hint: 'The bank refuses; seats are released.', variant: 'secondary' },
  { value: 'PENDING', label: 'Leave it pending', hint: 'No answer yet; the booking waits.', variant: 'secondary' },
  { value: 'TIMEOUT', label: 'Let it time out', hint: 'The bank never answers.', variant: 'secondary' },
]

/** The stand-in bank. Choosing an answer here is how a simulated payment is settled. */
export function CheckoutPage() {
  const { sessionId = '' } = useParams()
  const [copies, setCopies] = useState(1)
  const [deliver, setDeliver] = useState(true)

  const session = useQuery({ queryKey: ['checkout', sessionId], queryFn: () => api<Checkout>(`/sim-gateway/sessions/${sessionId}`), retry: false })
  const choose = useMutation({
    mutationFn: (outcome: Outcome) => api<Checkout>(`/sim-gateway/sessions/${sessionId}/outcome`, { method: 'POST', body: { outcome, copies, deliverCallback: deliver } }),
    onSuccess: () => session.refetch(),
  })

  const data = session.data
  const done = data && data.status !== 'CREATED'

  return (
    <div className="mx-auto w-full max-w-lg px-4 py-10 sm:px-6">
      <title>Simulated payment · Berthline</title>
      <Notice>This is a simulated payment page. No real money moves and no card is needed.</Notice>
      {session.isPending && <p role="status" className="mt-6 text-sm text-ink-muted">Loading…</p>}
      {session.isError && <div className="mt-6"><Notice tone="error">{session.error instanceof ApiError ? session.error.message : 'This payment link is not valid.'}</Notice></div>}
      {data && (
        <div className="mt-6 border border-line bg-surface p-5">
          <p className="text-sm text-ink-muted">Amount to pay</p>
          <p className="tabular text-3xl font-semibold">{formatMoney(data.amount)}</p>
          <p className="mt-1 font-mono text-xs text-ink-subtle">Reference {data.merchantRef}</p>

          {!done ? (
            <>
              <p className="mt-5 text-sm font-medium">What should the bank answer?</p>
              <ul className="mt-2 space-y-2">
                {outcomes.map((o) => (
                  <li key={o.value} className="flex flex-wrap items-center justify-between gap-2">
                    <Button variant={o.variant} pending={choose.isPending} onClick={() => choose.mutate(o.value)}>{o.label}</Button>
                    <span className="text-[13px] text-ink-subtle">{o.hint}</span>
                  </li>
                ))}
              </ul>
              <details className="mt-4 text-sm">
                <summary className="cursor-pointer text-ink-muted">Test the server's handling of messy callbacks</summary>
                <div className="mt-2 space-y-2">
                  <label className="flex items-center gap-2">Send the result
                    <select value={copies} onChange={(e) => setCopies(Number(e.target.value))} className="h-8 border border-line-strong bg-surface px-2">
                      {[1, 2, 3].map((n) => <option key={n} value={n}>{n}×</option>)}
                    </select>
                  </label>
                  <label className="flex items-center gap-2"><input type="checkbox" checked={deliver} onChange={(e) => setDeliver(e.target.checked)} /> Deliver the callback to the server</label>
                </div>
              </details>
              {choose.error instanceof ApiError && <div className="mt-4"><Notice tone="error">{choose.error.message}</Notice></div>}
            </>
          ) : (
            <div className="mt-5">
              <Notice tone={data.status === 'SUCCESS' ? 'success' : data.status === 'PENDING' ? 'info' : 'error'}>
                {{ SUCCESS: 'The bank approved the payment.', FAILED: 'The bank declined the payment.', PENDING: 'The payment is pending.', TIMED_OUT: 'The bank did not answer in time.', CREATED: '' }[data.status]}
              </Notice>
              <Link to={`/bookings/${data.merchantRef}`} className="mt-4 inline-block font-medium text-brand underline underline-offset-4">Back to your booking</Link>
            </div>
          )}
        </div>
      )}
    </div>
  )
}
