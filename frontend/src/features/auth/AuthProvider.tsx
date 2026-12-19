import { useQueryClient } from '@tanstack/react-query'
import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react'
import { api, onSessionExpired, refreshSession, setAccessToken, type Session, type User } from '../../lib/api'
import { AuthContext, type AuthContextValue, type RegisterInput } from './auth-context'

type State = { status: AuthContextValue['status']; user: User | null }

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient()
  const [state, setState] = useState<State>({ status: 'loading', user: null })

  const signedOut = useCallback(() => {
    setAccessToken(null)
    queryClient.clear() // drop every cached response that belonged to the old user
    setState({ status: 'anonymous', user: null })
  }, [queryClient])

  useEffect(() => {
    let active = true
    // Restores the session after a reload. Safe under StrictMode's double effect:
    // both runs share the same in-flight refresh.
    refreshSession().then((session) => {
      if (active) {
        setState(session ? { status: 'authenticated', user: session.user } : { status: 'anonymous', user: null })
      }
    })
    const unsubscribe = onSessionExpired(signedOut)
    return () => {
      active = false
      unsubscribe()
    }
  }, [signedOut])

  const startSession = useCallback((session: Session) => {
    setAccessToken(session.accessToken)
    setState({ status: 'authenticated', user: session.user })
    return session.user
  }, [])

  const value = useMemo<AuthContextValue>(
    () => ({
      ...state,
      login: async (email, password) =>
        startSession(await api<Session>('/auth/login', { method: 'POST', body: { email, password } })),
      register: async (input: RegisterInput) =>
        startSession(await api<Session>('/auth/register', { method: 'POST', body: input })),
      logout: async () => {
        try {
          await api<void>('/auth/logout', { method: 'POST' })
        } finally {
          signedOut() // sign out locally even if the server could not be reached
        }
      },
      updateUser: (user) => setState({ status: 'authenticated', user }),
    }),
    [state, startSession, signedOut],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}
