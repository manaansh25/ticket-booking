import { useMutation } from '@tanstack/react-query'
import { useRef, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { Button } from '../../components/ui/Button'
import { Notice } from '../../components/ui/Notice'
import { api, ApiError, newIdempotencyKey } from '../../lib/api'
import { formatPlainDate, localTime } from '../../lib/format'
import { berthNames, classNames } from '../../lib/labels'
import type { Booking, Quota, TravelClass } from '../../lib/types'
import { useAvailability } from '../search/useBookable'
import { SeatPicker, type PickedSeat } from './SeatPicker'

type PassengerForm = { name: string; age: string; gender: 'M' | 'F' | 'T'; berthPreference: string }
const blank = (): PassengerForm => ({ name: '', age: '', gender: 'M', berthPreference: '' })

const NAME = /^[\p{L} .'-]+$/u

function validate(p: PassengerForm): { name?: string; age?: string } {
  const e: { name?: string; age?: string } = {}
  if (!p.name.trim()) e.name = 'Enter the name.'
  else if (!NAME.test(p.name.trim())) e.name = "Letters, spaces and . ' - only."
  const age = Number(p.age)
  if (!p.age) e.age = 'Enter the age.'
  else if (!Number.isInteger(age) || age < 5 || age > 125) e.age = 'Age 5 to 125 (younger children travel without a seat).'
  return e
}

export function BookPage() {
  const [params] = useSearchParams()
  const navigate = useNavigate()
  const train = params.get('train') ?? ''
  const from = params.get('from') ?? ''
  const to = params.get('to') ?? ''
  const date = params.get('date') ?? ''
  const travelClass = (params.get('class') ?? '') as TravelClass
  const quota = (params.get('quota') === 'TATKAL' ? 'TATKAL' : 'GENERAL') as Quota

  const [passengers, setPassengers] = useState<PassengerForm[]>([blank()])
  const [mode, setMode] = useState<'AUTO' | 'MANUAL'>('AUTO')
  const [picked, setPicked] = useState<PickedSeat[]>([])
  const [confirmedOnly, setConfirmedOnly] = useState(false)
  const [submitted, setSubmitted] = useState(false)
  const attempt = useRef<{ body: string; key: string } | null>(null)

  const availability = useAvailability(train, from, to, date, quota)
  const cls = availability.data?.classes.find((c) => c.travelClass === travelClass)

  const create = useMutation({
    mutationFn: (body: unknown) => {
      // One key per distinct request: a retry of the same request cannot book twice.
      const text = JSON.stringify(body)
      if (attempt.current?.body !== text) attempt.current = { body: text, key: newIdempotencyKey() }
      return api<Booking>('/bookings', { method: 'POST', body, headers: { 'Idempotency-Key': attempt.current.key } })
    },
    onSuccess: (booking) => navigate(`/bookings/${booking.ref}`),
  })

  const update = (i: number, patch: Partial<PassengerForm>) => setPassengers((list) => list.map((p, j) => (j === i ? { ...p, ...patch } : p)))
  const errors = passengers.map(validate)
  const manualReady = mode === 'AUTO' || picked.length === passengers.length

  const submit = (e: React.FormEvent) => {
    e.preventDefault()
    setSubmitted(true)
    if (errors.some((x) => Object.keys(x).length) || !manualReady) return
    create.mutate({
      train, from, to, date, travelClass, quota,
      allocationMode: mode,
      confirmedOnly,
      passengers: passengers.map((p, i) => ({
        name: p.name.trim(),
        age: Number(p.age),
        gender: p.gender,
        berthPreference: mode === 'AUTO' && p.berthPreference ? p.berthPreference : undefined,
        seat: mode === 'MANUAL' ? { coachCode: picked[i].coachCode, seatNo: picked[i].seatNo } : undefined,
      })),
    })
  }

  if (!train || !from || !to || !date || !travelClass) {
    return <div className="mx-auto max-w-5xl px-4 py-10"><Notice tone="error">This booking link is incomplete. <Link className="underline" to="/">Start a new search</Link>.</Notice></div>
  }

  const journey = availability.data?.journey
  const bookingError = create.error instanceof ApiError ? create.error : null

  return (
    <div className="mx-auto w-full max-w-3xl px-4 py-8 sm:px-6">
      <title>Book {train} · Berthline</title>
      <h1 className="text-xl font-semibold">
        <span className="font-mono text-base text-ink-muted">{train}</span> {journey?.trainName}
      </h1>
      <p className="mt-1 text-sm text-ink-muted">
        {journey ? `${journey.from.name} (${from}) to ${journey.to.name} (${to})` : `${from} to ${to}`} · {formatPlainDate(date)}
        {journey && <> · departs {localTime(journey.departure)}</>} · {classNames[travelClass] ?? travelClass} · {quota === 'TATKAL' ? 'Tatkal' : 'General'} quota
      </p>

      {cls && cls.status !== 'AVAILABLE' && (
        <div className="mt-4">
          <Notice tone="info">
            {cls.status === 'RAC'
              ? 'No confirmed seats are left for your stretch. You can book RAC: you get a shared side berth and may move to a confirmed seat if others cancel.'
              : `No seats are left for your stretch. You can join the waiting list (about WL ${cls.waitlisted + 1}); you move up as others cancel.`}
          </Notice>
        </div>
      )}

      <form onSubmit={submit} noValidate className="mt-6 space-y-8">
        <fieldset>
          <legend className="text-sm font-semibold tracking-wide text-ink-muted uppercase">Passengers</legend>
          <div className="mt-3 space-y-4">
            {passengers.map((p, i) => (
              <div key={i} className="border border-line bg-surface p-4">
                <div className="flex items-center justify-between">
                  <span className="text-sm font-medium">Passenger {i + 1}</span>
                  {passengers.length > 1 && (
                    <button type="button" className="text-[13px] text-ink-muted underline underline-offset-4" onClick={() => { setPassengers((l) => l.filter((_, j) => j !== i)); setPicked([]) }}>
                      Remove
                    </button>
                  )}
                </div>
                <div className="mt-3 grid gap-3 sm:grid-cols-[1fr_6rem_8rem_9rem]">
                  <Field label="Name" error={submitted ? errors[i].name : undefined}>
                    <input value={p.name} onChange={(e) => update(i, { name: e.target.value })} autoComplete="off" className={inputClass(submitted && !!errors[i].name)} />
                  </Field>
                  <Field label="Age" error={submitted ? errors[i].age : undefined}>
                    <input inputMode="numeric" value={p.age} onChange={(e) => update(i, { age: e.target.value })} className={inputClass(submitted && !!errors[i].age)} />
                  </Field>
                  <Field label="Gender">
                    <select value={p.gender} onChange={(e) => update(i, { gender: e.target.value as PassengerForm['gender'] })} className={inputClass(false)}>
                      <option value="M">Male</option><option value="F">Female</option><option value="T">Transgender</option>
                    </select>
                  </Field>
                  <Field label="Berth preference">
                    <select value={p.berthPreference} disabled={mode === 'MANUAL'} onChange={(e) => update(i, { berthPreference: e.target.value })} className={inputClass(false)}>
                      <option value="">No preference</option>
                      {Object.entries(berthNames).map(([code, name]) => <option key={code} value={code}>{name}</option>)}
                    </select>
                  </Field>
                </div>
              </div>
            ))}
          </div>
          {passengers.length < 6 && (
            <Button variant="secondary" className="mt-3" onClick={() => { setPassengers((l) => [...l, blank()]); setPicked([]) }}>Add passenger</Button>
          )}
        </fieldset>

        <fieldset>
          <legend className="text-sm font-semibold tracking-wide text-ink-muted uppercase">Seats</legend>
          <div className="mt-3 flex flex-wrap gap-6 text-sm">
            <label className="flex items-center gap-2">
              <input type="radio" name="mode" checked={mode === 'AUTO'} onChange={() => setMode('AUTO')} /> Allocate for me
            </label>
            <label className={'flex items-center gap-2 ' + (quota === 'TATKAL' || !cls || cls.status !== 'AVAILABLE' ? 'text-ink-subtle' : '')}>
              <input type="radio" name="mode" disabled={quota === 'TATKAL' || !cls || cls.status !== 'AVAILABLE'} checked={mode === 'MANUAL'} onChange={() => setMode('MANUAL')} /> Choose on the coach map
            </label>
          </div>
          {quota === 'TATKAL' && <p className="mt-2 text-[13px] text-ink-subtle">Tatkal seats are allocated automatically.</p>}
          {mode === 'AUTO' && (
            <label className="mt-3 flex items-start gap-2 text-sm">
              <input type="checkbox" className="mt-1" checked={confirmedOnly} onChange={(e) => setConfirmedOnly(e.target.checked)} />
              <span>Book only if every passenger gets a confirmed seat (no RAC or waiting list).</span>
            </label>
          )}
          {mode === 'MANUAL' && journey && (
            <div className="mt-4">
              <p className="mb-3 text-sm text-ink-muted">
                Pick {passengers.length} seat{passengers.length > 1 ? 's' : ''}; they go to the passengers in order.
                Chosen: {picked.length}/{passengers.length}
                {picked.length > 0 && ' (' + picked.map((s, i) => `${passengers[i]?.name.trim() || `P${i + 1}`}: ${s.coachCode}/${s.seatNo}`).join(', ') + ')'}
              </p>
              <SeatPicker runId={journey.runId} from={from} to={to} quota={quota} travelClass={travelClass} picked={picked} max={passengers.length} onChange={setPicked} />
              {submitted && !manualReady && <p role="alert" className="mt-2 text-[13px] font-medium text-danger">Choose a seat for every passenger.</p>}
            </div>
          )}
        </fieldset>

        {bookingError && <Notice tone="error">{bookingError.message}</Notice>}
        <div className="flex items-center gap-4">
          <Button type="submit" pending={create.isPending}>{create.isPending ? 'Holding seats…' : 'Hold seats and continue'}</Button>
          <p className="text-[13px] text-ink-subtle">Seats are held for a few minutes while you pay. Nothing is charged yet.</p>
        </div>
      </form>
    </div>
  )
}

function inputClass(invalid: boolean) {
  return 'mt-1 block h-10 w-full rounded-[var(--radius-control)] border bg-surface px-2.5 text-[15px] disabled:bg-paper disabled:text-ink-subtle ' + (invalid ? 'border-danger' : 'border-line-strong')
}

function Field({ label, error, children }: { label: string; error?: string; children: React.ReactNode }) {
  return (
    <div>
      <label className="block text-sm font-medium">
        {label}
        {children}
      </label>
      {error && <p role="alert" className="mt-1 text-[13px] font-medium text-danger">{error}</p>}
    </div>
  )
}
