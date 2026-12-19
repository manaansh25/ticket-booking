import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { Notice } from '../../components/ui/Notice'
import { api, ApiError } from '../../lib/api'
import { formatDuration, formatPlainDate, localTime } from '../../lib/format'
import { classNames } from '../../lib/labels'
import type { ClassAvailability, Quota, SearchResult, TrainOption } from '../../lib/types'
import { SearchForm } from './SearchForm'
import { useAvailability } from './useBookable'

const DAYS = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']

export function SearchResultsPage() {
  const [params] = useSearchParams()
  const from = params.get('from') ?? ''
  const to = params.get('to') ?? ''
  const date = params.get('date') ?? ''
  const [sort, setSort] = useState<'DEPARTURE' | 'ARRIVAL' | 'DURATION'>('DEPARTURE')
  const [quota, setQuota] = useState<Quota>('GENERAL')

  const result = useQuery({
    queryKey: ['search', from, to, date, sort],
    queryFn: () => api<SearchResult>(`/search/trains?from=${from}&to=${to}&date=${date}&sort=${sort}`),
    enabled: Boolean(from && to && date),
    retry: false,
  })

  return (
    <div className="mx-auto w-full max-w-5xl px-4 py-8 sm:px-6">
      <title>{`Trains ${from} to ${to} · Berthline`}</title>
      <SearchForm initial={{ from, to, date }} />
      <div className="mt-8">
        {result.isPending && <p role="status" className="text-sm text-ink-muted">Searching…</p>}
        {result.isError && <Notice tone="error">{result.error instanceof ApiError ? result.error.message : 'Search failed.'}</Notice>}
        {result.data && (
          <>
            <div className="flex flex-wrap items-end justify-between gap-3">
              <h1 className="text-xl font-semibold">
                {result.data.from.name} to {result.data.to.name}
                <span className="ml-2 text-base font-normal text-ink-muted">{formatPlainDate(result.data.date)}</span>
              </h1>
              <div className="flex gap-4 text-sm">
                <label className="flex items-center gap-2">
                  Sort
                  <select value={sort} onChange={(e) => setSort(e.target.value as typeof sort)} className="h-8 border border-line-strong bg-surface px-2">
                    <option value="DEPARTURE">Departure</option>
                    <option value="ARRIVAL">Arrival</option>
                    <option value="DURATION">Duration</option>
                  </select>
                </label>
                <label className="flex items-center gap-2">
                  Quota
                  <select value={quota} onChange={(e) => setQuota(e.target.value as Quota)} className="h-8 border border-line-strong bg-surface px-2">
                    <option value="GENERAL">General</option>
                    <option value="TATKAL">Tatkal</option>
                  </select>
                </label>
              </div>
            </div>
            {result.data.trains.length === 0 ? (
              <div className="mt-6"><Notice>No trains run between these stations on this date.</Notice></div>
            ) : (
              <ul className="mt-5 space-y-4">
                {result.data.trains.map((t) => (
                  <TrainCard key={t.trainNumber} train={t} from={from} to={to} date={date} quota={quota} />
                ))}
              </ul>
            )}
            {result.data.trains.some((t) => t.distanceEstimated || t.runningDaysAssumed) && (
              <div className="mt-6">
                <Notice>
                  Distances marked "est." are estimated from station positions, and running days marked "assumed" are
                  assumed daily, because the public timetable data we use does not include them.
                </Notice>
              </div>
            )}
          </>
        )}
      </div>
    </div>
  )
}

function TrainCard({ train, from, to, date, quota }: { train: TrainOption; from: string; to: string; date: string; quota: Quota }) {
  // The journey date is when the passenger boards, which is what the search date means.
  const avail = useAvailability(train.trainNumber, from, to, date, quota)
  return (
    <li className="border border-line bg-surface p-4">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="font-medium">
          <span className="font-mono text-sm text-ink-muted">{train.trainNumber}</span> {train.trainName}
        </h2>
        <span className="text-xs tracking-wide text-ink-subtle uppercase">{train.category.replace('_', ' ')}</span>
      </div>
      <div className="mt-2 flex flex-wrap items-center gap-x-8 gap-y-1">
        <span className="tabular text-lg font-semibold">{localTime(train.departure)}</span>
        <span className="text-sm text-ink-muted">{formatDuration(train.durationMinutes)} · {train.distanceKm} km{train.distanceEstimated ? ' est.' : ''}</span>
        <span className="tabular text-lg font-semibold">{localTime(train.arrival)}</span>
      </div>
      <p className="mt-1 text-[13px] text-ink-subtle">
        Runs {train.runningDays.length === 7 ? 'daily' : train.runningDays.map((d) => DAYS.indexOf(d) >= 0 ? d.slice(0, 3) : d).join(', ')}
        {train.runningDaysAssumed ? ' (assumed)' : ''}
      </p>
      <div className="mt-3 flex flex-wrap gap-2">
        {avail.isPending && <span className="text-sm text-ink-subtle">Checking seats…</span>}
        {avail.isError && <span className="text-sm text-ink-subtle">{avail.error instanceof ApiError && avail.error.status === 404 ? 'Not open for booking on this date.' : 'Availability unavailable.'}</span>}
        {avail.data?.classes.map((c) => (
          <ClassTile key={c.travelClass} c={c} to={`/book?train=${train.trainNumber}&from=${from}&to=${to}&date=${date}&class=${c.travelClass}&quota=${quota}`} />
        ))}
      </div>
    </li>
  )
}

function ClassTile({ c, to }: { c: ClassAvailability; to: string }) {
  const label =
    c.status === 'AVAILABLE' ? `${c.available} available` : c.status === 'RAC' ? `RAC ${c.racAvailable}` : `WL ${c.waitlisted + 1}`
  const tone = c.status === 'AVAILABLE' ? 'text-success' : c.status === 'RAC' ? 'text-hold' : 'text-danger'
  return (
    <Link to={to} className="min-w-32 border border-line-strong px-3 py-2 hover:bg-paper">
      <span className="block text-sm font-medium">{c.travelClass} <span className="font-normal text-ink-muted">{classNames[c.travelClass]}</span></span>
      <span className={`block text-[13px] font-medium ${tone}`}>{label}</span>
    </Link>
  )
}
