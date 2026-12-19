/**
 * The single way the app talks to the backend.
 *
 * - The access token lives only in memory (never localStorage), so injected scripts
 *   cannot lift it from storage. A page reload restores the session from the HttpOnly
 *   refresh cookie instead.
 * - A 401 on a normal request triggers one session renewal, then one retry.
 * - Errors always surface as {@link ApiError}, built from the backend's problem JSON.
 */

const BASE = '/api/v1'

export type User = {
  id: number
  email: string
  fullName: string
  phone: string | null
  role: 'USER' | 'ADMIN'
  tatkalVerified: boolean
  createdAt: string
}

export type Session = {
  accessToken: string
  tokenType: 'Bearer'
  expiresInSeconds: number
  user: User
}

export type FieldError = { field: string; message: string }

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly fieldErrors: FieldError[]
  readonly requestId: string | undefined

  constructor(status: number, code: string, message: string, fieldErrors: FieldError[] = [], requestId?: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.fieldErrors = fieldErrors
    this.requestId = requestId
  }
}

let accessToken: string | null = null
const expiryListeners = new Set<() => void>()

export function setAccessToken(token: string | null) {
  accessToken = token
}

/** Called when the session can no longer be renewed, so the UI can sign the user out. */
export function onSessionExpired(listener: () => void): () => void {
  expiryListeners.add(listener)
  return () => expiryListeners.delete(listener)
}

let refreshInFlight: Promise<Session | null> | null = null

/**
 * Renews the session from the refresh cookie. Refresh tokens are single-use and the
 * server revokes the whole session if one is presented twice, so concurrent callers
 * share one request, and tabs take turns through the Web Locks API (each tab then
 * sends the cookie the previous tab received).
 */
export function refreshSession(): Promise<Session | null> {
  refreshInFlight ??= withTabLock('berthline-refresh', async () => {
    try {
      const response = await fetch(`${BASE}/auth/refresh`, { method: 'POST', credentials: 'same-origin' })
      if (!response.ok) {
        setAccessToken(null)
        return null
      }
      const session = (await response.json()) as Session
      setAccessToken(session.accessToken)
      return session
    } catch {
      return null // server unreachable: treat as signed out rather than crash
    }
  }).finally(() => {
    refreshInFlight = null
  })
  return refreshInFlight
}

type RequestOptions = {
  method?: 'GET' | 'POST' | 'PATCH' | 'PUT' | 'DELETE'
  body?: unknown
  /** Extra headers, such as Idempotency-Key. */
  headers?: Record<string, string>
}

/** A fresh key for one attempt at a state-changing call; a retry of the same attempt reuses it. */
export function newIdempotencyKey(): string {
  return crypto.randomUUID()
}

export async function api<T>(path: string, { method = 'GET', body, headers }: RequestOptions = {}): Promise<T> {
  const send = () =>
    fetch(BASE + path, {
      method,
      credentials: 'same-origin',
      headers: {
        Accept: 'application/json, application/problem+json',
        ...headers,
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    })

  let response = await networkSafe(send)

  // Auth endpoints answer 401 for wrong passwords; only other calls mean "token expired".
  if (response.status === 401 && !path.startsWith('/auth/')) {
    const renewed = await refreshSession()
    if (renewed) {
      response = await networkSafe(send)
    } else {
      expiryListeners.forEach((listener) => listener())
    }
  }

  if (!response.ok) {
    throw await toApiError(response)
  }
  if (response.status === 204) {
    return undefined as T
  }
  return (await response.json()) as T
}

async function networkSafe(send: () => Promise<Response>): Promise<Response> {
  try {
    return await send()
  } catch {
    throw new ApiError(0, 'NETWORK_ERROR', 'Cannot reach Berthline. Check your connection and try again.')
  }
}

async function toApiError(response: Response): Promise<ApiError> {
  try {
    const problem = (await response.json()) as {
      code?: string
      detail?: string
      title?: string
      errors?: FieldError[]
      requestId?: string
    }
    return new ApiError(
      response.status,
      problem.code ?? 'UNKNOWN',
      problem.detail ?? problem.title ?? 'Something went wrong.',
      problem.errors ?? [],
      problem.requestId,
    )
  } catch {
    return new ApiError(response.status, 'UNKNOWN', 'Something went wrong. Please try again.')
  }
}

async function withTabLock<T>(name: string, task: () => Promise<T>): Promise<T> {
  if (typeof navigator !== 'undefined' && navigator.locks) {
    return navigator.locks.request(name, task)
  }
  return task()
}

/** Downloads a protected file (the bearer token cannot ride on a plain link) and saves it. */
export async function downloadFile(path: string, fallbackName: string): Promise<void> {
  const send = () =>
    fetch(BASE + path, {
      credentials: 'same-origin',
      headers: { Accept: 'application/pdf, application/problem+json', ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}) },
    })
  let response = await networkSafe(send)
  if (response.status === 401 && (await refreshSession())) {
    response = await networkSafe(send)
  }
  if (!response.ok) {
    throw await toApiError(response)
  }
  const disposition = response.headers.get('Content-Disposition') ?? ''
  const name = /filename="?([^";]+)"?/.exec(disposition)?.[1] ?? fallbackName
  const url = URL.createObjectURL(await response.blob())
  const link = document.createElement('a')
  link.href = url
  link.download = name
  document.body.append(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}
