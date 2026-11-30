"use client";

/*
 * Dashboard (/app): the user's workspaces, most recently updated first, and a form to create one.
 * Creating navigates straight into the new workspace, the most likely next step.
 */
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState, type FormEvent } from "react";
import { useBreadcrumbs } from "@/components/app/AppShell";
import { Alert } from "@/components/ui/Alert";
import { EmptyState, PageHeader } from "@/components/ui/Basics";
import { Button } from "@/components/ui/Button";
import { LoadingState } from "@/components/ui/Spinner";
import { TextField } from "@/components/ui/TextField";
import { ApiError, api, errorMessage } from "@/lib/api";
import { formatRelative } from "@/lib/format";
import { roleLabel } from "@/lib/labels";
import type { Page, Workspace } from "@/lib/types";
import { useApi } from "@/lib/useApi";

export default function DashboardPage() {
  useBreadcrumbs([{ label: "Workspaces" }]);
  const { data, error, loading, reload } = useApi<Page<Workspace>>("/workspaces?size=100");
  const [creating, setCreating] = useState(false);

  return (
    <>
      <PageHeader
        title="Workspaces"
        description="A workspace holds projects, documents and conversations. Only its members can see it."
        actions={!creating && <Button onClick={() => setCreating(true)}>New workspace</Button>}
      />
      {creating && <CreateWorkspace onCancel={() => setCreating(false)} />}
      {loading && <LoadingState label="Loading workspaces…" />}
      {error ? <Alert onRetry={reload}>{errorMessage(error)}</Alert> : null}
      {data && data.content.length === 0 && !creating && (
        <EmptyState title="No workspaces yet" action={<Button onClick={() => setCreating(true)}>Create your first workspace</Button>}>
          Start with one for a subject you study or work on, for example “Thesis” or “Interview prep”.
        </EmptyState>
      )}
      {data && data.content.length > 0 && (
        <ul className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
          {data.content.map((w) => (
            <li key={w.id}>
              <Link
                href={`/app/w/${w.id}`}
                className="flex h-full flex-col gap-2 rounded-lg border border-border bg-surface p-5 transition-colors hover:border-primary focus-visible:outline-2 focus-visible:outline-primary"
              >
                <span className="flex items-start justify-between gap-2">
                  <span className="font-medium text-fg">{w.name}</span>
                  <span className="rounded-full bg-surface-muted px-2 py-0.5 text-xs text-fg-muted">{roleLabel(w.role)}</span>
                </span>
                {w.description && <span className="line-clamp-2 text-sm text-fg-muted">{w.description}</span>}
                <span className="mt-auto text-xs text-fg-muted">Updated {formatRelative(w.updatedAt)}</span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </>
  );
}

function CreateWorkspace({ onCancel }: { onCancel: () => void }) {
  const router = useRouter();
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setSaving(true);
    setError(null);
    setFieldErrors({});
    try {
      const ws = await api<Workspace>("/workspaces", { method: "POST", body: { name, description } });
      router.push(`/app/w/${ws.id}`);
    } catch (err) {
      if (err instanceof ApiError && Object.keys(err.fieldErrors).length) setFieldErrors(err.fieldErrors);
      else setError(errorMessage(err));
      setSaving(false);
    }
  }

  return (
    <form onSubmit={onSubmit} className="mb-6 flex flex-col gap-4 rounded-lg border border-border bg-surface p-5" aria-label="New workspace">
      {error && <Alert>{error}</Alert>}
      <div className="grid gap-4 md:grid-cols-2">
        <TextField label="Name" required maxLength={100} autoFocus value={name} onChange={(e) => setName(e.target.value)} error={fieldErrors.name} />
        <TextField label="Description (optional)" maxLength={1000} value={description} onChange={(e) => setDescription(e.target.value)} error={fieldErrors.description} />
      </div>
      <div className="flex gap-2">
        <Button type="submit" loading={saving}>
          Create workspace
        </Button>
        <Button variant="ghost" onClick={onCancel} disabled={saving}>
          Cancel
        </Button>
      </div>
    </form>
  );
}
