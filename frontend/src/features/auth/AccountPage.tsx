import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type ReactNode } from 'react'
import { useForm } from 'react-hook-form'
import { Button } from '../../components/ui/Button'
import { Notice } from '../../components/ui/Notice'
import { TextField } from '../../components/ui/TextField'
import { api, ApiError, type User } from '../../lib/api'
import { formatDate } from '../../lib/format'
import { applyServerErrors } from '../../lib/forms'
import { useAuth } from './auth-context'
import { normalisePhone, passwordSchema, profileSchema, type PasswordValues, type ProfileValues } from './schemas'

export function AccountPage() {
  const me = useQuery({ queryKey: ['me'], queryFn: () => api<User>('/me') })

  return (
    <div className="mx-auto w-full max-w-5xl px-4 pt-10 pb-20 sm:px-6">
      <title>Your account · Berthline</title>
      <h1 className="text-[28px] leading-tight font-semibold tracking-tight">Your account</h1>
      {me.data && (
        <p className="mt-2 text-[15px] text-ink-muted">
          {me.data.email} · member since {formatDate(me.data.createdAt)}
        </p>
      )}

      {me.isPending && <p role="status" className="mt-10 text-sm text-ink-muted">Loading your details…</p>}
      {me.isError && (
        <div className="mt-8">
          <Notice tone="error">Your details could not be loaded. {me.error.message}</Notice>
        </div>
      )}
      {me.data && (
        <div className="mt-10 divide-y divide-line border-y border-line">
          <Section title="Profile" description="Your name is printed on tickets. Your mobile number is optional.">
            <ProfileForm user={me.data} />
          </Section>
          <Section title="Password" description="Changing it signs you out on every other device.">
            <PasswordForm email={me.data.email} />
          </Section>
        </div>
      )}
    </div>
  )
}

/** Settings row: what it is on the left, the form on the right. Stacks on small screens. */
function Section({ title, description, children }: { title: string; description: string; children: ReactNode }) {
  return (
    <section className="grid gap-6 py-8 md:grid-cols-[240px_minmax(0,1fr)] md:gap-12">
      <div>
        <h2 className="text-base font-semibold">{title}</h2>
        <p className="mt-1 text-sm text-ink-muted">{description}</p>
      </div>
      <div className="max-w-md">{children}</div>
    </section>
  )
}

function ProfileForm({ user }: { user: User }) {
  const queryClient = useQueryClient()
  const { updateUser } = useAuth()
  const [result, setResult] = useState<{ tone: 'success' | 'error'; text: string } | null>(null)
  const { register, handleSubmit, setError, reset, formState } = useForm<ProfileValues>({
    resolver: zodResolver(profileSchema),
    defaultValues: { fullName: user.fullName, phone: user.phone ?? '' },
  })

  const save = useMutation({
    mutationFn: (values: ProfileValues) =>
      api<User>('/me', {
        method: 'PATCH',
        body: { fullName: values.fullName, phone: normalisePhone(values.phone) },
      }),
    onSuccess: (updated) => {
      queryClient.setQueryData(['me'], updated)
      updateUser(updated)
      reset({ fullName: updated.fullName, phone: updated.phone ?? '' })
      setResult({ tone: 'success', text: 'Profile saved.' })
    },
    onError: (error) => {
      const message = applyServerErrors(error, setError, ['fullName', 'phone'])
      setResult(message ? { tone: 'error', text: message } : null)
    },
  })

  return (
    <form noValidate onSubmit={handleSubmit((values) => { setResult(null); save.mutate(values) })} className="space-y-5">
      {result && <Notice tone={result.tone}>{result.text}</Notice>}
      <TextField label="Full name" autoComplete="name" {...register('fullName')} error={formState.errors.fullName?.message} />
      <TextField label="Mobile number" type="tel" autoComplete="tel" placeholder="+91 98765 43210" {...register('phone')} error={formState.errors.phone?.message} />
      <Button type="submit" variant="secondary" pending={save.isPending} disabled={!formState.isDirty}>
        {save.isPending ? 'Saving…' : 'Save profile'}
      </Button>
    </form>
  )
}

function PasswordForm({ email }: { email: string }) {
  const { login } = useAuth()
  const [result, setResult] = useState<{ tone: 'success' | 'error'; text: string } | null>(null)
  const { register, handleSubmit, setError, reset, formState } = useForm<PasswordValues>({
    resolver: zodResolver(passwordSchema),
    defaultValues: { currentPassword: '', newPassword: '' },
  })

  const change = useMutation({
    mutationFn: async (values: PasswordValues) => {
      await api<void>('/me/password', { method: 'POST', body: values })
      // The server ends every session, this one included; open a fresh one.
      await login(email, values.newPassword)
    },
    onSuccess: () => {
      reset()
      setResult({ tone: 'success', text: 'Password changed. Other devices have been signed out.' })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.code === 'WRONG_CURRENT_PASSWORD') {
        setError('currentPassword', { type: 'server', message: 'This is not your current password' })
        return
      }
      const message = applyServerErrors(error, setError, ['currentPassword', 'newPassword'])
      setResult(message ? { tone: 'error', text: message } : null)
    },
  })

  return (
    <form noValidate onSubmit={handleSubmit((values) => { setResult(null); change.mutate(values) })} className="space-y-5">
      {result && <Notice tone={result.tone}>{result.text}</Notice>}
      {/* Lets password managers know which account the new password belongs to. */}
      <input type="email" name="username" autoComplete="username" value={email} readOnly hidden />
      <TextField label="Current password" type="password" autoComplete="current-password" {...register('currentPassword')} error={formState.errors.currentPassword?.message} />
      <TextField label="New password" type="password" autoComplete="new-password" hint="At least 8 characters." {...register('newPassword')} error={formState.errors.newPassword?.message} />
      <Button type="submit" variant="secondary" pending={change.isPending}>
        {change.isPending ? 'Changing…' : 'Change password'}
      </Button>
    </form>
  )
}
