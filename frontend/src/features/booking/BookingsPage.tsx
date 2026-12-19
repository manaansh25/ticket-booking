import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { Button } from '../../components/ui/Button'
import { Notice } from '../../components/ui/Notice'
import { StatusBadge } from '../../components/ui/StatusBadge'
import { api, ApiError } from '../../lib/api'
import { formatLocalDateTime, formatMoney } from '../../lib/format'
import type { BookingSummary, PageResponse } from '../../lib/types'

export function BookingsPage() {
  const [page, setPage] = useState(0)
  const list = useQuery({
    queryKey: ['bookings', page],
    queryFn: () => api<PageResponse<BookingSummary>>(`/bookings?page=${page}&size=10`),
    placeholderData: (prev) => prev,
  })

  return (
    <div className="mx-auto w-full max-w-3xl px-4 py-8 sm:px-6">
      <title>Your bookings · Berthline</title>
      <h1 className="text-xl font-semibold">Your bookings</h1>
      {list.isPending && <p role="status" className="mt-6 text-sm text-ink-muted">Loading…</p>}
      {list.isError && <div className="mt-6"><Notice tone="error">{list.error instanceof ApiError ? list.error.message : 'Could not load bookings.'}</Notice></div>}
      {list.data && list.data.content.length === 0 && (
        <div className="mt-6"><Notice>No bookings yet. <Link to="/" className="underline">Search for a train</Link> to make one.</Notice></div>
      )}
      <ul className="mt-5 space-y-3">
        {list.data?.content.map((b) => (
          <li key={b.ref}>
            <Link to={`/bookings/${b.ref}`} className="block border border-line bg-surface p-4 hover:bg-paper">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="font-medium"><span className="font-mono text-sm text-ink-muted">{b.train.number}</span> {b.train.name}</span>
                <StatusBadge status={b.status} />
              </div>
              <p className="mt-1 text-sm text-ink-muted">{b.from.code} to {b.to.code} · {formatLocalDateTime(b.departure)} · {b.travelClass} · {b.passengers} passenger{b.passengers > 1 ? 's' : ''}</p>
              <p className="mt-1 text-sm"><span className="tabular">{formatMoney(b.fareTotal)}</span>{b.pnr && <span className="ml-3 font-mono text-ink-muted">PNR {b.pnr}</span>}</p>
            </Link>
          </li>
        ))}
      </ul>
      {list.data && list.data.totalPages > 1 && (
        <div className="mt-5 flex items-center gap-3 text-sm">
          <Button variant="secondary" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>Newer</Button>
          <span className="text-ink-muted">Page {page + 1} of {list.data.totalPages}</span>
          <Button variant="secondary" disabled={page + 1 >= list.data.totalPages} onClick={() => setPage((p) => p + 1)}>Older</Button>
        </div>
      )}
    </div>
  )
}
