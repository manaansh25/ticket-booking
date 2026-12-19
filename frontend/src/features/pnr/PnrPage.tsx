import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { Button } from '../../components/ui/Button'
import { Notice } from '../../components/ui/Notice'
import { api, ApiError } from '../../lib/api'
import { formatLocalDateTime } from '../../lib/format'
import { classNames } from '../../lib/labels'
import type { PnrStatus } from '../../lib/types'

export function PnrPage() {
  const [params, setParams] = useSearchParams()
  const pnr = params.get('pnr') ?? ''
  const [text, setText] = useState(pnr)
  const valid = /^[1-9][0-9]{9}$/.test(pnr)

  const status = useQuery({ queryKey: ['pnr', pnr], queryFn: () => api<PnrStatus>(`/pnr/${pnr}`), enabled: valid, retry: false })

  return (
    <div className="mx-auto w-full max-w-3xl px-4 py-8 sm:px-6">
      <title>PNR status · Berthline</title>
      <h1 className="text-xl font-semibold">PNR status</h1>
      <form className="mt-4 flex flex-wrap items-end gap-3" onSubmit={(e) => { e.preventDefault(); setParams({ pnr: text.trim() }) }}>
        <label className="block text-sm font-medium">
          10-digit PNR
          <input value={text} onChange={(e) => setText(e.target.value)} inputMode="numeric" maxLength={10} autoComplete="off" className="mt-1.5 block h-10 w-48 border border-line-strong bg-surface px-3 font-mono text-[15px] tracking-wider" />
        </label>
        <Button type="submit">Check status</Button>
      </form>
      {pnr && !valid && <div className="mt-5"><Notice tone="error">A PNR is 10 digits and does not start with 0.</Notice></div>}
      {status.isPending && valid && <p role="status" className="mt-6 text-sm text-ink-muted">Looking up…</p>}
      {status.isError && <div className="mt-5"><Notice tone="error">{status.error instanceof ApiError && status.error.status === 429 ? 'Too many lookups. Wait a minute and try again.' : status.error instanceof ApiError && status.error.status === 404 ? 'No ticket was found for this PNR.' : 'Could not look up this PNR.'}</Notice></div>}
      {status.data && (
        <div className="mt-6 border border-line bg-surface p-5">
          <h2 className="font-medium"><span className="font-mono text-sm text-ink-muted">{status.data.train.number}</span> {status.data.train.name}</h2>
          <p className="mt-1 text-sm text-ink-muted">{status.data.from.name} ({status.data.from.code}) to {status.data.to.name} ({status.data.to.code})</p>
          <p className="text-sm text-ink-muted">Departs {formatLocalDateTime(status.data.departure)} · {classNames[status.data.travelClass]} · {status.data.quota === 'TATKAL' ? 'Tatkal' : 'General'}</p>
          <table className="mt-4 w-full text-left text-sm">
            <thead className="border-b border-line text-[13px] text-ink-muted"><tr><th className="py-2 font-medium">Passenger</th><th className="py-2 font-medium">Booked</th><th className="py-2 font-medium">Current</th></tr></thead>
            <tbody>
              {status.data.passengers.map((p) => (
                <tr key={p.number} className="border-b border-line last:border-0">
                  <td className="py-2">{p.number}. {p.name}</td><td className="py-2">{p.bookingStatus}</td><td className="py-2 font-medium">{p.currentStatus}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <p className="mt-3 text-[13px] text-ink-subtle">Names are partly hidden. Chart preparation is not simulated.</p>
        </div>
      )}
    </div>
  )
}
