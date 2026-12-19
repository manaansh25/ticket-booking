import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { Button } from '../../components/ui/Button'
import { Notice } from '../../components/ui/Notice'
import { TextField } from '../../components/ui/TextField'
import { applyServerErrors } from '../../lib/forms'
import { safeNext, useAuth } from './auth-context'
import { AuthPageLayout } from './AuthPageLayout'
import { normalisePhone, registerSchema, type RegisterValues } from './schemas'

export function RegisterPage() {
  const { register: createAccount } = useAuth()
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const [formError, setFormError] = useState<string | null>(null)
  const { register, handleSubmit, setError, formState } = useForm<RegisterValues>({
    resolver: zodResolver(registerSchema),
    defaultValues: { fullName: '', email: '', phone: '', password: '' },
  })
  const { errors, isSubmitting } = formState

  const onSubmit = async (values: RegisterValues) => {
    setFormError(null)
    try {
      await createAccount({
        fullName: values.fullName,
        email: values.email,
        phone: values.phone ? normalisePhone(values.phone) : null,
        password: values.password,
      })
      navigate(safeNext(params.get('next')), { replace: true })
    } catch (error) {
      setFormError(applyServerErrors(error, setError, ['fullName', 'email', 'phone', 'password']))
    }
  }

  return (
    <AuthPageLayout
      title="Create your account"
      intro="You need an account to hold seats and book tickets. All bookings on Berthline are simulated."
      footer={
        <>
          Already registered?{' '}
          <Link to={`/login${params.size ? `?${params}` : ''}`} className="font-medium text-brand underline-offset-4 hover:underline">
            Sign in
          </Link>
        </>
      }
    >
      <form noValidate onSubmit={handleSubmit(onSubmit)} className="space-y-5">
        {formError && <Notice tone="error">{formError}</Notice>}
        <TextField label="Full name" autoComplete="name" autoFocus hint="As it should appear on tickets." {...register('fullName')} error={errors.fullName?.message} />
        <TextField label="Email address" type="email" autoComplete="email" {...register('email')} error={errors.email?.message} />
        <TextField label="Mobile number" type="tel" autoComplete="tel" hint="Optional." placeholder="+91 98765 43210" {...register('phone')} error={errors.phone?.message} />
        <TextField label="Password" type="password" autoComplete="new-password" hint="At least 8 characters." {...register('password')} error={errors.password?.message} />
        <Button type="submit" pending={isSubmitting} className="w-full">
          {isSubmitting ? 'Creating account…' : 'Create account'}
        </Button>
      </form>
    </AuthPageLayout>
  )
}
