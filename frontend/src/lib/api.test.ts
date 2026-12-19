import { beforeEach, describe, expect, it, vi } from 'vitest'
import { api, ApiError, onSessionExpired, refreshSession, setAccessToken } from './api'

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': status >= 400 ? 'application/problem+json' : 'application/json' },
  })
}

const session = (token: string) => ({
  accessToken: token,
  tokenType: 'Bearer',
  expiresInSeconds: 900,
  user: { id: 1, email: 'a@example.com', fullName: 'A', phone: null, role: 'USER', tatkalVerified: false, createdAt: '2026-12-08T00:00:00Z' },
})

describe('api', () => {
  const fetchMock = vi.fn<typeof fetch>()

  beforeEach(() => {
    vi.stubGlobal('fetch', fetchMock)
    fetchMock.mockReset()
    setAccessToken(null)
  })

  it('turns a problem response into an ApiError with field errors', async () => {
    fetchMock.mockResolvedValueOnce(
      json(400, {
        code: 'VALIDATION_FAILED',
        detail: 'One or more fields are invalid.',
        errors: [{ field: 'email', message: 'must be a well-formed email address' }],
        requestId: 'req-1',
      }),
    )

    const error = await api('/auth/register', { method: 'POST', body: {} }).catch((e: unknown) => e)

    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ status: 400, code: 'VALIDATION_FAILED', requestId: 'req-1' })
    expect((error as ApiError).fieldErrors).toEqual([{ field: 'email', message: 'must be a well-formed email address' }])
  })

  it('renews an expired session once and retries with the new token', async () => {
    setAccessToken('old')
    fetchMock
      .mockResolvedValueOnce(json(401, { code: 'UNAUTHENTICATED' }))
      .mockResolvedValueOnce(json(200, session('new')))
      .mockResolvedValueOnce(json(200, { ok: true }))

    await expect(api('/me')).resolves.toEqual({ ok: true })

    expect(fetchMock).toHaveBeenCalledTimes(3)
    expect(fetchMock.mock.calls[1][0]).toBe('/api/v1/auth/refresh')
    const retryHeaders = fetchMock.mock.calls[2][1]?.headers as Record<string, string>
    expect(retryHeaders.Authorization).toBe('Bearer new')
  })

  it('reports an expired session when renewal fails', async () => {
    setAccessToken('old')
    const expired = vi.fn()
    const unsubscribe = onSessionExpired(expired)
    fetchMock
      .mockResolvedValueOnce(json(401, { code: 'UNAUTHENTICATED' }))
      .mockResolvedValueOnce(json(401, { code: 'INVALID_REFRESH_TOKEN' }))

    await expect(api('/me')).rejects.toMatchObject({ status: 401 })

    expect(expired).toHaveBeenCalledOnce()
    unsubscribe()
  })

  it('does not try to renew when a sign-in is rejected', async () => {
    fetchMock.mockResolvedValueOnce(json(401, { code: 'INVALID_CREDENTIALS', detail: 'Email or password is incorrect.' }))

    await expect(api('/auth/login', { method: 'POST', body: {} })).rejects.toMatchObject({
      code: 'INVALID_CREDENTIALS',
      message: 'Email or password is incorrect.',
    })
    expect(fetchMock).toHaveBeenCalledOnce()
  })

  it('sends one refresh request for simultaneous callers', async () => {
    fetchMock.mockResolvedValue(json(200, session('t')))

    await Promise.all([refreshSession(), refreshSession(), refreshSession()])

    expect(fetchMock).toHaveBeenCalledOnce()
  })

  it('reports an unreachable server clearly', async () => {
    fetchMock.mockRejectedValueOnce(new TypeError('Failed to fetch'))

    await expect(api('/me')).rejects.toMatchObject({ status: 0, code: 'NETWORK_ERROR' })
  })
})
