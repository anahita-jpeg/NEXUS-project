/*
 * Labelled text input (TextField) and textarea (TextArea), sharing one wrapper for label, hint and error.
 * The error is linked to the control via aria-describedby and marks it aria-invalid, so assistive technology
 * announces the error together with the field.
 */
import { useId, type InputHTMLAttributes, type ReactNode, type TextareaHTMLAttributes } from "react";

interface FieldChrome {
  label: string;
  error?: string;
  hint?: string;
  className?: string;
}

const CONTROL =
  "w-full rounded-md border bg-surface px-3 py-2 text-sm text-fg placeholder:text-fg-muted " +
  "focus:outline-2 focus:outline-offset-0 focus:outline-primary disabled:opacity-60";

function Field({ id, label, error, hint, className = "", children }: FieldChrome & { id: string; children: ReactNode }) {
  return (
    <div className={`flex flex-col gap-1.5 ${className}`}>
      <label htmlFor={id} className="text-sm font-medium text-fg">
        {label}
      </label>
      {children}
      {hint && !error && (
        <p id={`${id}-hint`} className="text-xs text-fg-muted">
          {hint}
        </p>
      )}
      {error && (
        <p id={`${id}-error`} className="text-xs text-danger">
          {error}
        </p>
      )}
    </div>
  );
}

function a11y(id: string, error?: string, hint?: string) {
  const describedBy = [hint && !error ? `${id}-hint` : null, error ? `${id}-error` : null].filter(Boolean).join(" ");
  return { id, "aria-invalid": error ? true : undefined, "aria-describedby": describedBy || undefined };
}

export function TextField({ label, error, hint, className, ...input }: FieldChrome & InputHTMLAttributes<HTMLInputElement>) {
  const id = useId();
  return (
    <Field id={id} label={label} error={error} hint={hint} className={className}>
      <input {...a11y(id, error, hint)} className={`${CONTROL} h-10 ${error ? "border-danger" : "border-border"}`} {...input} />
    </Field>
  );
}

export function TextArea({ label, error, hint, className, ...area }: FieldChrome & TextareaHTMLAttributes<HTMLTextAreaElement>) {
  const id = useId();
  return (
    <Field id={id} label={label} error={error} hint={hint} className={className}>
      <textarea {...a11y(id, error, hint)} className={`${CONTROL} min-h-20 resize-y ${error ? "border-danger" : "border-border"}`} {...area} />
    </Field>
  );
}

/** A native <select> with the same chrome. */
export function SelectField({ label, error, hint, className, children, ...select }: FieldChrome & React.SelectHTMLAttributes<HTMLSelectElement>) {
  const id = useId();
  return (
    <Field id={id} label={label} error={error} hint={hint} className={className}>
      <select {...a11y(id, error, hint)} className={`${CONTROL} h-10 ${error ? "border-danger" : "border-border"}`} {...select}>
        {children}
      </select>
    </Field>
  );
}
