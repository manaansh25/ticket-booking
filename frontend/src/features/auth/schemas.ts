import { z } from 'zod'

// Mirrors the backend rules (auth/api/AuthDtos.java), so most mistakes are caught
// before a request is sent. The server still validates everything.

const email = z
  .string()
  .trim()
  .min(1, 'Enter your email address')
  .max(254, 'Email address is too long')
  .pipe(z.email('Enter a valid email address, like name@example.com'))

/** BCrypt reads at most 72 bytes; some characters take several bytes. */
const withinBcryptLimit = (value: string) => new TextEncoder().encode(value).length <= 72

const newPassword = z
  .string()
  .min(8, 'Use at least 8 characters')
  .refine(withinBcryptLimit, 'Password is too long')

/** Spaces and dashes are allowed while typing and removed before sending. */
export function normalisePhone(value: string): string {
  return value.replace(/[\s-]/g, '')
}

const phone = z
  .string()
  .trim()
  .refine((value) => value === '' || /^\+?[0-9]{10,15}$/.test(normalisePhone(value)), 'Enter 10 to 15 digits, optionally starting with +')

export const loginSchema = z.object({
  email,
  password: z.string().min(1, 'Enter your password'),
})

export const registerSchema = z.object({
  fullName: z.string().trim().min(1, 'Enter your name').max(100, 'Name is too long'),
  email,
  phone,
  password: newPassword,
})

export const profileSchema = z.object({
  fullName: z.string().trim().min(1, 'Enter your name').max(100, 'Name is too long'),
  phone,
})

export const passwordSchema = z.object({
  currentPassword: z.string().min(1, 'Enter your current password'),
  newPassword,
})

export type LoginValues = z.infer<typeof loginSchema>
export type RegisterValues = z.infer<typeof registerSchema>
export type ProfileValues = z.infer<typeof profileSchema>
export type PasswordValues = z.infer<typeof passwordSchema>
