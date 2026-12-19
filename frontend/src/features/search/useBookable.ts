import { useQuery } from '@tanstack/react-query'
import { api } from '../../lib/api'
import type { Availability, Quota } from '../../lib/types'

export function useAvailability(train: string, from: string, to: string, date: string, quota: Quota, enabled = true) {
  return useQuery({
    queryKey: ['availability', train, from, to, date, quota],
    queryFn: () => api<Availability>(`/availability?train=${train}&from=${from}&to=${to}&date=${date}&quota=${quota}`),
    enabled,
    refetchInterval: 30_000,
  })
}
