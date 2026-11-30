/*
 * Inline message box. Errors use role="alert" (announced immediately); info/success use role="status".
 * `onRetry` adds a retry action, used for failed loads.
 */
import type { ReactNode } from "react";
import { Button } from "./Button";

type Tone = "error" | "info" | "success" | "warning";

const TONES: Record<Tone, string> = {
  error: "bg-danger-soft text-danger border-danger/30",
  info: "bg-primary-soft text-fg border-primary/30",
  success: "bg-success-soft text-success border-success/30",
  warning: "bg-warning-soft text-warning border-warning/30",
};

export function Alert({ tone = "error", title, children, onRetry }: {
  tone?: Tone;
  title?: string;
  children?: ReactNode;
  onRetry?: () => void;
}) {
  return (
    <div role={tone === "error" ? "alert" : "status"} className={`flex items-start justify-between gap-4 rounded-md border px-4 py-3 text-sm ${TONES[tone]}`}>
      <div>
        {title && <p className="font-medium">{title}</p>}
        {children && <div className={title ? "mt-0.5" : ""}>{children}</div>}
      </div>
      {onRetry && (
        <Button variant="secondary" size="sm" onClick={onRetry}>
          Try again
        </Button>
      )}
    </div>
  );
}
