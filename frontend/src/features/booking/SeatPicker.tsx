import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { api } from '../../lib/api'
import { berthNames } from '../../lib/labels'
import type { CoachStrip, Quota, SeatMap, SeatView, TravelClass } from '../../lib/types'

export type PickedSeat = { coachCode: string; seatNo: number; berthType: string }

type Props = {
  runId: number
  from: string
  to: string
  quota: Quota
  travelClass: TravelClass
  picked: PickedSeat[]
  max: number
  onChange: (next: PickedSeat[]) => void
}

const stateStyle: Record<SeatView['state'], string> = {
  AVAILABLE: 'border-line-strong bg-surface hover:border-brand hover:bg-brand-soft',
  BOOKED: 'border-line bg-paper text-ink-subtle line-through',
  HELD: 'border-hold/40 bg-hold-soft text-hold',
  OTHER_QUOTA: 'border-line bg-paper text-ink-subtle',
  RAC_BERTH: 'border-line bg-paper text-ink-subtle',
}

const stateName: Record<SeatView['state'], string> = {
  AVAILABLE: 'free', BOOKED: 'booked', HELD: 'held by someone else', OTHER_QUOTA: 'other quota', RAC_BERTH: 'shared RAC berth',
}

export function SeatPicker({ runId, from, to, quota, travelClass, picked, max, onChange }: Props) {
  const client = useQueryClient()
  const [coach, setCoach] = useState<string | null>(null)

  const strip = useQuery({
    queryKey: ['coaches', runId, from, to, quota, travelClass],
    queryFn: () => api<CoachStrip>(`/runs/${runId}/coaches?from=${from}&to=${to}&quota=${quota}&travelClass=${travelClass}`),
  })
  const coaches = strip.data?.coaches ?? []
  const current = coach ?? coaches.find((c) => c.available > 0)?.coachCode ?? coaches[0]?.coachCode ?? null

  const map = useQuery({
    queryKey: ['seat-map', runId, current, from, to, quota],
    queryFn: () => api<SeatMap>(`/runs/${runId}/coaches/${current}/seat-map?from=${from}&to=${to}&quota=${quota}`),
    enabled: Boolean(current),
  })

  // Live updates: another booking changed this run, so reload the maps.
  useEffect(() => {
    const source = new EventSource(`/api/v1/runs/${runId}/events`)
    const refresh = () => {
      void client.invalidateQueries({ queryKey: ['seat-map', runId] })
      void client.invalidateQueries({ queryKey: ['coaches', runId] })
    }
    source.addEventListener('seats-changed', refresh)
    return () => source.close()
  }, [runId, client])

  const toggle = (seat: SeatView) => {
    if (!current || seat.state !== 'AVAILABLE') return
    const exists = picked.findIndex((p) => p.coachCode === current && p.seatNo === seat.seatNo)
    if (exists >= 0) {
      onChange(picked.filter((_, i) => i !== exists))
    } else if (picked.length < max) {
      onChange([...picked, { coachCode: current, seatNo: seat.seatNo, berthType: seat.berthType }])
    }
  }

  if (strip.isPending) return <p role="status" className="text-sm text-ink-muted">Loading coaches…</p>
  if (strip.isError) return <p role="alert" className="text-sm text-danger">Could not load the coaches.</p>

  const seats = map.data?.seats ?? []
  const minRow = Math.min(...seats.map((s) => s.gridRow), 0)
  const minCol = Math.min(...seats.map((s) => s.gridCol), 0)
  const cols = map.data ? map.data.gridCols : 1

  return (
    <div>
      <div role="tablist" aria-label="Coaches" className="flex flex-wrap gap-1.5">
        {coaches.map((c) => (
          <button
            key={c.coachCode}
            type="button"
            role="tab"
            aria-selected={c.coachCode === current}
            onClick={() => setCoach(c.coachCode)}
            className={'border px-3 py-1.5 text-sm ' + (c.coachCode === current ? 'border-brand bg-brand text-white' : 'border-line-strong bg-surface hover:bg-paper')}
          >
            {c.coachCode} <span className={c.coachCode === current ? 'text-white/80' : 'text-ink-subtle'}>· {c.available} free</span>
          </button>
        ))}
      </div>

      <div className="mt-4 overflow-x-auto">
        {map.isPending && <p role="status" className="text-sm text-ink-muted">Loading seat map…</p>}
        {map.data && (
          <div
            role="group"
            aria-label={`Coach ${current} seat map`}
            className="inline-grid gap-1.5 border border-line bg-paper p-3"
            style={{ gridTemplateColumns: `repeat(${cols + (minCol < 0 ? 1 : 0)}, 3rem)` }}
          >
            {seats.map((seat) => {
              const isPicked = picked.some((p) => p.coachCode === current && p.seatNo === seat.seatNo)
              const berth = berthNames[seat.berthType] ?? seat.berthType
              return (
                <button
                  key={seat.seatId}
                  type="button"
                  disabled={seat.state !== 'AVAILABLE' && !isPicked}
                  aria-pressed={isPicked}
                  aria-label={`Seat ${seat.seatNo}, ${berth}, ${isPicked ? 'selected' : stateName[seat.state]}`}
                  onClick={() => toggle(seat)}
                  style={{ gridRow: seat.gridRow - minRow + 1, gridColumn: seat.gridCol - minCol + 1 }}
                  className={'h-11 border text-[13px] leading-tight ' + (isPicked ? 'border-brand bg-brand text-white' : stateStyle[seat.state])}
                >
                  <span className="tabular block font-medium">{seat.seatNo}</span>
                  <span className="block text-[10px] opacity-80">{seat.berthType}</span>
                </button>
              )
            })}
          </div>
        )}
      </div>

      <ul className="mt-3 flex flex-wrap gap-x-5 gap-y-1 text-[13px] text-ink-muted">
        <li><Swatch className="border-line-strong bg-surface" /> Free</li>
        <li><Swatch className="border-brand bg-brand" /> Your choice</li>
        <li><Swatch className="border-hold/40 bg-hold-soft" /> Held by someone checking out</li>
        <li><Swatch className="border-line bg-paper" /> Booked or not selectable</li>
      </ul>
    </div>
  )
}

function Swatch({ className }: { className: string }) {
  return <span aria-hidden="true" className={`mr-1.5 inline-block size-3 border align-[-1px] ${className}`} />
}
