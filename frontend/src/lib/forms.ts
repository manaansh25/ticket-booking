import type { FieldValues, Path, UseFormSetError } from 'react-hook-form'
import { ApiError } from './api'

/**
 * Puts the server's field-level validation messages next to the matching inputs.
 * Returns the message to show at form level for anything that is not tied to a field.
 */
export function applyServerErrors<T extends FieldValues>(
  error: unknown,
  setError: UseFormSetError<T>,
  fields: readonly Path<T>[],
): string | null {
  if (!(error instanceof ApiError)) {
    return 'Something went wrong. Please try again.'
  }
  const unmatched = error.fieldErrors.filter((fieldError) => {
    const field = fields.find((name) => name === fieldError.field)
    if (field) {
      setError(field, { type: 'server', message: capitalise(fieldError.message) })
    }
    return !field
  })
  if (error.fieldErrors.length > 0 && unmatched.length === 0) {
    return null
  }
  return error.message
}

function capitalise(text: string): string {
  return text.charAt(0).toUpperCase() + text.slice(1)
}
