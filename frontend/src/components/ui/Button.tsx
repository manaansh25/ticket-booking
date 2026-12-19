import type { ButtonHTMLAttributes } from 'react'
import { buttonClass, type ButtonVariant } from './button-styles'

type ButtonProps = ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: ButtonVariant
  /** Disables the button and tells assistive technology that work is in progress. */
  pending?: boolean
}

export function Button({ variant = 'primary', pending = false, className = '', disabled, ...props }: ButtonProps) {
  return (
    <button
      type="button"
      {...props}
      disabled={disabled || pending}
      aria-busy={pending || undefined}
      className={buttonClass(variant, 'md', className)}
    />
  )
}
