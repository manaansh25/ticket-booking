import { useQuery } from '@tanstack/react-query'
import { useEffect, useId, useState } from 'react'
import { api } from '../../lib/api'
import type { StationSuggestion } from '../../lib/types'

type Props = {
  label: string
  /** Station code, or '' when nothing is chosen. */
  value: string
  onChange: (code: string, name: string) => void
  error?: string
}

/** Type a code or a name; pick from the list. The chosen station's code is the value. */
export function StationPicker({ label, value, onChange, error }: Props) {
  const id = useId()
  const [text, setText] = useState(value)
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(0)
  const [debounced, setDebounced] = useState('')

  useEffect(() => {
    const timer = setTimeout(() => setDebounced(text.trim()), 200)
    return () => clearTimeout(timer)
  }, [text])

  const suggestions = useQuery({
    queryKey: ['stations', debounced],
    queryFn: () => api<StationSuggestion[]>(`/stations?query=${encodeURIComponent(debounced)}&limit=8`),
    enabled: open && debounced.length >= 2,
    staleTime: 5 * 60_000,
  })
  const items = suggestions.data ?? []

  const choose = (s: StationSuggestion) => {
    setText(`${s.name} (${s.code})`)
    setOpen(false)
    onChange(s.code, s.name)
  }

  return (
    <div className="relative">
      <label htmlFor={id} className="block text-sm font-medium">{label}</label>
      <input
        id={id}
        role="combobox"
        aria-expanded={open && items.length > 0}
        aria-controls={`${id}-list`}
        aria-autocomplete="list"
        aria-invalid={error ? true : undefined}
        autoComplete="off"
        value={text}
        placeholder="City or station code"
        onChange={(e) => {
          setText(e.target.value)
          setOpen(true)
          setActive(0)
          if (value) onChange('', '') // typing again clears the earlier choice
        }}
        onFocus={() => setOpen(true)}
        onBlur={() => setTimeout(() => setOpen(false), 120)}
        onKeyDown={(e) => {
          if (e.key === 'ArrowDown') { e.preventDefault(); setActive((a) => Math.min(a + 1, items.length - 1)) }
          else if (e.key === 'ArrowUp') { e.preventDefault(); setActive((a) => Math.max(a - 1, 0)) }
          else if (e.key === 'Enter' && open && items[active]) { e.preventDefault(); choose(items[active]) }
          else if (e.key === 'Escape') setOpen(false)
        }}
        className={'mt-1.5 block h-10 w-full rounded-[var(--radius-control)] border bg-surface px-3 text-[15px] ' + (error ? 'border-danger' : 'border-line-strong hover:border-ink-muted')}
      />
      {open && items.length > 0 && (
        <ul id={`${id}-list`} role="listbox" className="absolute z-20 mt-1 max-h-64 w-full overflow-auto border border-line-strong bg-surface shadow-sm">
          {items.map((s, i) => (
            <li
              key={s.code}
              role="option"
              aria-selected={i === active}
              onMouseDown={(e) => { e.preventDefault(); choose(s) }}
              className={'flex cursor-pointer items-baseline justify-between gap-3 px-3 py-2 text-sm ' + (i === active ? 'bg-brand-soft' : '')}
            >
              <span>{s.name}{s.state ? <span className="text-ink-subtle">, {s.state}</span> : null}</span>
              <span className="font-mono text-xs text-ink-muted">{s.code}</span>
            </li>
          ))}
        </ul>
      )}
      {error && <p className="mt-1.5 text-[13px] font-medium text-danger">{error}</p>}
    </div>
  )
}
