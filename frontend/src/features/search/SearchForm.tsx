import { useState } from 'react'
import { useNavigate } from 'react-router'
import { Button } from '../../components/ui/Button'
import { todayIst } from '../../lib/format'
import { StationPicker } from './StationPicker'

export function SearchForm({ initial }: { initial?: { from: string; to: string; date: string } }) {
  const navigate = useNavigate()
  const [from, setFrom] = useState(initial?.from ?? '')
  const [to, setTo] = useState(initial?.to ?? '')
  const [date, setDate] = useState(initial?.date ?? todayIst(1))
  const [errors, setErrors] = useState<{ from?: string; to?: string; date?: string }>({})

  const submit = (e: React.FormEvent) => {
    e.preventDefault()
    const next: typeof errors = {}
    if (!from) next.from = 'Choose a station from the list.'
    if (!to) next.to = 'Choose a station from the list.'
    if (from && from === to) next.to = 'Choose a different station.'
    if (!date) next.date = 'Pick a date.'
    setErrors(next)
    if (Object.keys(next).length === 0) {
      navigate(`/trains?from=${from}&to=${to}&date=${date}`)
    }
  }

  return (
    <form onSubmit={submit} noValidate className="grid gap-4 border border-line bg-surface p-4 sm:grid-cols-[1fr_1fr_11rem_auto] sm:items-end">
      <StationPicker label="From" value={from} onChange={(c) => setFrom(c)} error={errors.from} />
      <StationPicker label="To" value={to} onChange={(c) => setTo(c)} error={errors.to} />
      <div>
        <label htmlFor="journey-date" className="block text-sm font-medium">Date</label>
        <input
          id="journey-date"
          type="date"
          value={date}
          min={todayIst()}
          max={todayIst(60)}
          onChange={(e) => setDate(e.target.value)}
          aria-invalid={errors.date ? true : undefined}
          className="mt-1.5 block h-10 w-full rounded-[var(--radius-control)] border border-line-strong bg-surface px-3 text-[15px]"
        />
        {errors.date && <p className="mt-1.5 text-[13px] font-medium text-danger">{errors.date}</p>}
      </div>
      <Button type="submit">Find trains</Button>
    </form>
  )
}
