import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router'
import { Button } from '../../components/ui/Button'
import { Notice } from '../../components/ui/Notice'
import { api, ApiError } from '../../lib/api'
import { formatDateTime } from '../../lib/format'
import type { AppNotification, PageResponse } from '../../lib/types'

export function NotificationsPage() {
  const client = useQueryClient()
  const list = useQuery({ queryKey: ['notifications', 'list'], queryFn: () => api<PageResponse<AppNotification>>('/notifications?size=50') })
  const refresh = () => client.invalidateQueries({ queryKey: ['notifications'] })
  const markRead = useMutation({ mutationFn: (id: number) => api(`/notifications/${id}/read`, { method: 'POST' }), onSuccess: refresh })
  const markAll = useMutation({ mutationFn: () => api('/notifications/read-all', { method: 'POST' }), onSuccess: refresh })

  return (
    <div className="mx-auto w-full max-w-3xl px-4 py-8 sm:px-6">
      <title>Notifications · Berthline</title>
      <div className="flex items-center justify-between">
        <h1 className="text-xl font-semibold">Notifications</h1>
        <Button variant="secondary" onClick={() => markAll.mutate()} pending={markAll.isPending} disabled={!list.data?.content.some((n) => !n.readAt)}>Mark all as read</Button>
      </div>
      <p className="mt-1 text-[13px] text-ink-subtle">Emails are simulated: they are written to a log and never sent.</p>
      {list.isPending && <p role="status" className="mt-6 text-sm text-ink-muted">Loading…</p>}
      {list.isError && <div className="mt-6"><Notice tone="error">{list.error instanceof ApiError ? list.error.message : 'Could not load notifications.'}</Notice></div>}
      {list.data?.content.length === 0 && <div className="mt-6"><Notice>Nothing yet. Booking, cancellation and waiting-list updates will appear here.</Notice></div>}
      <ul className="mt-5 space-y-3">
        {list.data?.content.map((n) => (
          <li key={n.id} className={'border p-4 ' + (n.readAt ? 'border-line bg-paper' : 'border-line-strong bg-surface')}>
            <div className="flex items-start justify-between gap-3">
              <p className={n.readAt ? 'text-ink-muted' : 'font-medium'}>{!n.readAt && <span className="sr-only">Unread: </span>}{n.title}</p>
              <span className="shrink-0 text-xs text-ink-subtle">{formatDateTime(n.createdAt)}</span>
            </div>
            <p className="mt-1 text-sm text-ink-muted">{n.body}</p>
            <div className="mt-2 flex gap-4 text-[13px]">
              {n.bookingRef && <Link className="text-brand underline underline-offset-4" to={`/bookings/${n.bookingRef}`}>View booking</Link>}
              {!n.readAt && <button type="button" className="text-ink-muted underline underline-offset-4" onClick={() => markRead.mutate(n.id)}>Mark as read</button>}
            </div>
          </li>
        ))}
      </ul>
    </div>
  )
}
