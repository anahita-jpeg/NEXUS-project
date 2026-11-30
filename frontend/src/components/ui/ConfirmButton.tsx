"use client";

/*
 * Two-step destructive action: the first click turns the button into "Confirm / Cancel", the second performs it.
 * Lighter than a modal dialog, and it keeps focus where the user is. The confirmation resets after 6 seconds so a
 * forgotten armed button cannot be triggered by accident later.
 */
import { useEffect, useState } from "react";
import { Button } from "./Button";

export function ConfirmButton({ label, confirmLabel = "Confirm", onConfirm, size = "sm" }: {
  label: string;
  confirmLabel?: string;
  onConfirm: () => Promise<unknown> | void;
  size?: "sm" | "md";
}) {
  const [armed, setArmed] = useState(false);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!armed) return;
    const t = setTimeout(() => setArmed(false), 6000);
    return () => clearTimeout(t);
  }, [armed]);

  if (!armed) {
    return (
      <Button variant="dangerGhost" size={size} onClick={() => setArmed(true)}>
        {label}
      </Button>
    );
  }
  return (
    <span className="inline-flex items-center gap-1">
      <Button
        variant="danger"
        size={size}
        loading={busy}
        onClick={async () => {
          setBusy(true);
          try {
            await onConfirm();
          } finally {
            setBusy(false);
            setArmed(false);
          }
        }}
      >
        {confirmLabel}
      </Button>
      <Button variant="ghost" size={size} onClick={() => setArmed(false)} disabled={busy}>
        Cancel
      </Button>
    </span>
  );
}
