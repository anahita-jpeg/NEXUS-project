"use client";

/*
 * Inline rename form used by the workspace, project and conversation headers. `onSave` performs the PATCH; a
 * failure (e.g. a duplicate project name, HTTP 409) is shown inline and the form stays open.
 */
import { useState, type FormEvent } from "react";
import { errorMessage } from "@/lib/api";
import { Alert } from "./Alert";
import { Button } from "./Button";
import { TextField } from "./TextField";

export function RenameForm({ label, initial, onSave, onCancel, maxLength = 100 }: {
  label: string;
  initial: string;
  onSave: (value: string) => Promise<void>;
  onCancel: () => void;
  maxLength?: number;
}) {
  const [value, setValue] = useState(initial);
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setSaving(true);
    setError(null);
    try {
      await onSave(value.trim());
    } catch (err) {
      setError(errorMessage(err));
      setSaving(false);
    }
  }

  return (
    <form onSubmit={onSubmit} className="mb-6 flex flex-col gap-3 rounded-lg border border-border bg-surface p-4" aria-label={label}>
      {error && <Alert>{error}</Alert>}
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end">
        <TextField label={label} className="flex-1" required maxLength={maxLength} autoFocus value={value} onChange={(e) => setValue(e.target.value)} />
        <div className="flex gap-2">
          <Button type="submit" loading={saving}>
            Save
          </Button>
          <Button variant="ghost" onClick={onCancel} disabled={saving}>
            Cancel
          </Button>
        </div>
      </div>
    </form>
  );
}
