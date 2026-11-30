"use client";

/* Projects tab: list of the workspace's projects (links to the project page) and a create form. */
import Link from "next/link";
import { useState, type FormEvent } from "react";
import { Alert } from "@/components/ui/Alert";
import { EmptyState, SectionTitle } from "@/components/ui/Basics";
import { Button } from "@/components/ui/Button";
import { LoadingState } from "@/components/ui/Spinner";
import { TextField } from "@/components/ui/TextField";
import { ApiError, api, errorMessage } from "@/lib/api";
import { formatRelative } from "@/lib/format";
import type { Page, Project } from "@/lib/types";
import { useApi } from "@/lib/useApi";

export function ProjectsPanel({ workspaceId, canEdit }: { workspaceId: string; canEdit: boolean }) {
  const { data, error, loading, reload } = useApi<Page<Project>>(`/workspaces/${workspaceId}/projects?size=100`);
  const [creating, setCreating] = useState(false);

  return (
    <section aria-labelledby="projects-title">
      <SectionTitle actions={canEdit && !creating && <Button size="sm" onClick={() => setCreating(true)}>New project</Button>}>
        <span id="projects-title">Projects</span>
      </SectionTitle>
      {creating && <CreateProject workspaceId={workspaceId} onDone={() => { setCreating(false); reload(); }} />}
      {loading && <LoadingState label="Loading projects…" />}
      {error ? <Alert onRetry={reload}>{errorMessage(error)}</Alert> : null}
      {data && data.content.length === 0 && !creating && (
        <EmptyState title="No projects yet" action={canEdit && <Button onClick={() => setCreating(true)}>Create a project</Button>}>
          Projects group related documents, for example one per course, client or topic.
        </EmptyState>
      )}
      {data && data.content.length > 0 && (
        <ul className="divide-y divide-border overflow-hidden rounded-lg border border-border bg-surface">
          {data.content.map((p) => (
            <li key={p.id}>
              <Link href={`/app/w/${workspaceId}/p/${p.id}`} className="flex items-center justify-between gap-4 px-5 py-4 hover:bg-surface-muted">
                <span className="min-w-0">
                  <span className="block truncate font-medium text-fg">{p.name}</span>
                  {p.description && <span className="block truncate text-sm text-fg-muted">{p.description}</span>}
                </span>
                <span className="shrink-0 text-xs text-fg-muted">Updated {formatRelative(p.updatedAt)}</span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function CreateProject({ workspaceId, onDone }: { workspaceId: string; onDone: () => void }) {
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
      await api<Project>(`/workspaces/${workspaceId}/projects`, { method: "POST", body: { name, description } });
      onDone();
    } catch (err) {
      if (err instanceof ApiError && Object.keys(err.fieldErrors).length) setFieldErrors(err.fieldErrors);
      else setError(errorMessage(err));
      setSaving(false);
    }
  }

  return (
    <form onSubmit={onSubmit} className="mb-4 flex flex-col gap-4 rounded-lg border border-border bg-surface p-5" aria-label="New project">
      {error && <Alert>{error}</Alert>}
      <div className="grid gap-4 md:grid-cols-2">
        <TextField label="Name" required maxLength={100} autoFocus value={name} onChange={(e) => setName(e.target.value)} error={fieldErrors.name} />
        <TextField label="Description (optional)" maxLength={1000} value={description} onChange={(e) => setDescription(e.target.value)} error={fieldErrors.description} />
      </div>
      <div className="flex gap-2">
        <Button type="submit" loading={saving}>
          Create project
        </Button>
        <Button variant="ghost" onClick={onDone} disabled={saving}>
          Cancel
        </Button>
      </div>
    </form>
  );
}
