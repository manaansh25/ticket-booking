import type { BookingStatus, TravelClass } from './types'

export const classNames: Record<TravelClass, string> = {
  SL: 'Sleeper',
  '3A': 'AC 3 Tier',
  '2A': 'AC 2 Tier',
  '1A': 'First AC',
  CC: 'AC Chair Car',
  EC: 'Executive Chair',
}

export const bookingStatusLabel: Record<BookingStatus, string> = {
  LOCKED: 'Seats held',
  PAYMENT_PENDING: 'Payment pending',
  CONFIRMED: 'Confirmed',
  PAYMENT_FAILED: 'Payment failed',
  EXPIRED: 'Expired',
  CANCELLED: 'Cancelled',
  PARTIALLY_CANCELLED: 'Partly cancelled',
}

/** Berth codes as printed on a ticket. */
export const berthNames: Record<string, string> = {
  LB: 'Lower', MB: 'Middle', UB: 'Upper', SL: 'Side lower', SU: 'Side upper', WS: 'Window', MS: 'Middle', AS: 'Aisle',
}

/** "CNF", "RAC 3", "WL 5" - how a passenger's place reads on a ticket. */
export function placeLabel(p: { status: string; coachCode: string | null; seatNo: number | null; berthType: string | null; racNo: number | null; wlNo: number | null; waitlistPosition: number | null }): string {
  switch (p.status) {
    case 'CNF':
      return p.coachCode ? `${p.coachCode}/${p.seatNo}${p.berthType ? ` ${p.berthType}` : ''}` : 'Confirmed'
    case 'RAC':
      return `RAC ${p.racNo ?? ''}`.trim()
    case 'WL':
      return `WL ${p.waitlistPosition ?? p.wlNo ?? ''}`.trim()
    case 'CAN':
      return 'Cancelled'
    default:
      return p.status
  }
}
