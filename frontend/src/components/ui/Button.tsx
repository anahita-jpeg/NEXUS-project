/*
 * The one button of the app. Every action uses it, so focus rings, disabled and loading behaviour are identical
 * everywhere. `loading` disables the button and shows a spinner, which prevents double submits.
 */
import type { ButtonHTMLAttributes } from "react";
import { Spinner } from "./Spinner";

/** dangerGhost: a quiet destructive action (e.g. the first step of a ConfirmButton) that still reads as destructive. */
type Variant = "primary" | "secondary" | "danger" | "ghost" | "dangerGhost";
type Size = "sm" | "md";

const VARIANTS: Record<Variant, string> = {
  primary: "bg-primary text-primary-fg hover:bg-primary-hover border border-transparent",
  secondary: "bg-surface text-fg border border-border hover:bg-surface-muted",
  danger: "bg-danger text-danger-fg border border-transparent hover:opacity-90",
  ghost: "bg-transparent text-fg-muted border border-transparent hover:bg-surface-muted hover:text-fg",
  dangerGhost: "bg-transparent text-danger border border-transparent hover:bg-danger-soft",
};

const SIZES: Record<Size, string> = {
  sm: "h-8 px-3 text-sm gap-1.5",
  md: "h-10 px-4 text-sm gap-2",
};

export interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: Variant;
  size?: Size;
  loading?: boolean;
}

export function Button({ variant = "primary", size = "md", loading = false, disabled, className = "", children, type = "button", ...rest }: ButtonProps) {
  return (
    <button
      type={type}
      disabled={disabled || loading}
      aria-busy={loading || undefined}
      className={`inline-flex items-center justify-center rounded-md font-medium transition-colors cursor-pointer
        focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary
        disabled:cursor-not-allowed disabled:opacity-60 ${VARIANTS[variant]} ${SIZES[size]} ${className}`}
      {...rest}
    >
      {loading && <Spinner size="sm" />}
      {children}
    </button>
  );
}
