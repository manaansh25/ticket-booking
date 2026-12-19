import { useQuery } from '@tanstack/react-query'
import { api } from '../../lib/api'
import { useAuth } from '../auth/auth-context'

export function useUnreadCount() {
  const { status } = useAuth()
  return useQuery({
    queryKey: ['notifications', 'unread'],
    queryFn: () => api<{ unread: number }>('/notifications/unread-count'),
    enabled: status === 'authenticated',
    refetchInterval: 30_000,
  })
}
