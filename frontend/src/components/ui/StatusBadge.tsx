import { bookingStatusLabel } from '../../lib/labels'
import type { BookingStatus } from '../../lib/types'

const tone: Record<BookingStatus, string> = {
  LOCKED: 'border-hold/40 bg-hold-soft text-hold',
  PAYMENT_PENDING: 'border-hold/40 bg-hold-soft text-hold',
  CONFIRMED: 'border-success/30 bg-success-soft text-success',
  PARTIALLY_CANCELLED: 'border-hold/40 bg-hold-soft text-hold',
  PAYMENT_FAILED: 'border-danger/30 bg-danger-soft text-danger',
  EXPIRED: 'border-line bg-paper text-ink-muted',
  CANCELLED: 'border-line bg-paper text-ink-muted',
}

/** Text carries the meaning; colour only reinforces it. */
export function StatusBadge({ status }: { status: BookingStatus }) {
  return <span className={`inline-block border px-2 py-0.5 text-xs font-medium ${tone[status]}`}>{bookingStatusLabel[status]}</span>
}
