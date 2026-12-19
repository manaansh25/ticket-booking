import { createContext, useContext } from 'react'
import type { User } from '../../lib/api'

export type RegisterInput = { fullName: string; email: string; phone: string | null; password: string }

export type AuthContextValue = {
  /** 'loading' only while the saved session is being restored on page load. */
  status: 'loading' | 'authenticated' | 'anonymous'
  user: User | null
  login: (email: string, password: string) => Promise<User>
  register: (input: RegisterInput) => Promise<User>
  logout: () => Promise<void>
  /** Replaces the cached user after a profile change. */
  updateUser: (user: User) => void
}

export const AuthContext = createContext<AuthContextValue | null>(null)

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext)
  if (!context) {
    throw new Error('useAuth must be used inside <AuthProvider>')
  }
  return context
}

/** Only same-site paths, so a crafted ?next= link cannot send users to another site after sign-in. */
export function safeNext(next: string | null, fallback = '/account'): string {
  return next && next.startsWith('/') && !next.startsWith('//') ? next : fallback
}
