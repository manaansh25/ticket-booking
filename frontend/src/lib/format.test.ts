import { describe, expect, it } from 'vitest'
import { formatDuration, formatLocalDateTime, formatMoney, formatPlainDate, localTime } from './format'
import { placeLabel } from './labels'

describe('format', () => {
  it('shows station-local timestamps as they are, without shifting time zones', () => {
    expect(localTime('2026-12-12T16:30:00')).toBe('16:30')
    expect(formatLocalDateTime('2026-12-12T16:30:00')).toBe('12 Dec 2026, 16:30')
    expect(formatPlainDate('2026-12-12')).toBe('12 Dec 2026')
  })

  it('formats durations and rupees', () => {
    expect(formatDuration(425)).toBe('7h 05m')
    expect(formatMoney(1234.5)).toContain('1,234.50')
  })

  it('labels a passenger place the way a ticket does', () => {
    const base = { coachCode: null, seatNo: null, berthType: null, racNo: null, wlNo: null, waitlistPosition: null }
    expect(placeLabel({ ...base, status: 'CNF', coachCode: 'B2', seatNo: 14, berthType: 'LB' })).toBe('B2/14 LB')
    expect(placeLabel({ ...base, status: 'RAC', racNo: 3 })).toBe('RAC 3')
    expect(placeLabel({ ...base, status: 'WL', wlNo: 9, waitlistPosition: 4 })).toBe('WL 4')
    expect(placeLabel({ ...base, status: 'CAN' })).toBe('Cancelled')
  })
})
