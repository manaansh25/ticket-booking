/** Dates are stored in UTC and shown in Indian Standard Time. */
const IST = 'Asia/Kolkata'

const dateFormat = new Intl.DateTimeFormat('en-IN', {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
  timeZone: IST,
})

export function formatDate(iso: string): string {
  return dateFormat.format(new Date(iso))
}

const timeFormat = new Intl.DateTimeFormat('en-IN', { hour: '2-digit', minute: '2-digit', hour12: false, timeZone: IST })
const dateTimeFormat = new Intl.DateTimeFormat('en-IN', {
  day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false, timeZone: IST,
})
const money = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', minimumFractionDigits: 2 })

/** Instants from the API (UTC) shown in IST. */
export function formatDateTime(iso: string): string {
  return dateTimeFormat.format(new Date(iso))
}

export function formatInstantTime(iso: string): string {
  return timeFormat.format(new Date(iso))
}

/** The API sends station-local timestamps without an offset ("2026-12-12T16:30:00"); show them as they are. */
export function formatLocalDateTime(local: string): string {
  const [date, time] = local.split('T')
  return `${formatPlainDate(date)}, ${time.slice(0, 5)}`
}

export function localTime(local: string): string {
  return local.split('T')[1].slice(0, 5)
}

export function formatPlainDate(date: string): string {
  const [y, m, d] = date.split('-').map(Number)
  return dateFormat.format(new Date(Date.UTC(y, m - 1, d, 12)))
}

export function formatMoney(amount: number | string): string {
  return money.format(Number(amount))
}

export function formatDuration(minutes: number): string {
  return `${Math.floor(minutes / 60)}h ${String(minutes % 60).padStart(2, '0')}m`
}

/** Today's date in India as yyyy-mm-dd, for date inputs. */
export function todayIst(offsetDays = 0): string {
  const now = new Date(Date.now() + offsetDays * 86_400_000)
  return new Intl.DateTimeFormat('en-CA', { timeZone: IST }).format(now)
}
