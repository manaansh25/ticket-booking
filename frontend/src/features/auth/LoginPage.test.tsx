import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createQueryClient } from '../../app/query-client'
import { routes } from '../../app/routes'
import { setAccessToken } from '../../lib/api'
import { AuthProvider } from './AuthProvider'

function respond(status: number, body: unknown) {
  return Promise.resolve(new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } }))
}

const user = { id: 7, email: 'asha@example.com', fullName: 'Asha Rao', phone: null, role: 'USER', tatkalVerified: false, createdAt: '2026-12-01T00:00:00Z' }

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(
    <QueryClientProvider client={createQueryClient()}>
      <AuthProvider>
        <RouterProvider router={router} />
      </AuthProvider>
    </QueryClientProvider>,
  )
  return router
}

describe('sign in', () => {
  const fetchMock = vi.fn<typeof fetch>()

  beforeEach(() => {
    vi.stubGlobal('fetch', fetchMock)
    fetchMock.mockReset()
    setAccessToken(null)
  })

  it('checks the form before sending anything', async () => {
    fetchMock.mockImplementation(() => respond(401, { code: 'INVALID_REFRESH_TOKEN' })) // no saved session
    renderAt('/login')

    await userEvent.click(await screen.findByRole('button', { name: 'Sign in' }))

    expect(await screen.findByText('Enter your email address')).toBeInTheDocument()
    expect(screen.getByText('Enter your password')).toBeInTheDocument()
    expect(screen.getByLabelText('Email address')).toHaveAttribute('aria-invalid', 'true')
    expect(fetchMock.mock.calls.some(([url]) => url === '/api/v1/auth/login')).toBe(false)
  })

  it('shows the server message when the password is wrong', async () => {
    fetchMock.mockImplementation((url) =>
      url === '/api/v1/auth/login'
        ? respond(401, { code: 'INVALID_CREDENTIALS', detail: 'Email or password is incorrect.' })
        : respond(401, { code: 'INVALID_REFRESH_TOKEN' }),
    )
    renderAt('/login')

    await userEvent.type(await screen.findByLabelText('Email address'), 'asha@example.com')
    await userEvent.type(screen.getByLabelText('Password'), 'wrong-password')
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Email or password is incorrect.')
  })

  it('returns to the page that asked for sign-in', async () => {
    fetchMock.mockImplementation((url) => {
      if (url === '/api/v1/auth/login') {
        return respond(200, { accessToken: 'token', tokenType: 'Bearer', expiresInSeconds: 900, user })
      }
      if (url === '/api/v1/me') {
        return respond(200, user)
      }
      if (url === '/api/v1/notifications/unread-count') {
        return respond(200, { unread: 0 })
      }
      return respond(401, { code: 'INVALID_REFRESH_TOKEN' })
    })
    const router = renderAt('/account')

    // Not signed in, so the account page redirects to sign-in first.
    await userEvent.type(await screen.findByLabelText('Email address'), 'asha@example.com')
    expect(router.state.location.pathname).toBe('/login')
    await userEvent.type(screen.getByLabelText('Password'), 'correct-password')
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))

    expect(await screen.findByRole('heading', { name: 'Your account' })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/account')
  })
})
