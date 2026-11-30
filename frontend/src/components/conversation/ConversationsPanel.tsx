"use client";

/*
 * Conversations tab: the user's own conversations in this workspace (most recently active first) and a form to start
 * a new one, optionally limited to one project. Starting one opens the chat page.
 */
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState, type FormEvent } from "react";
import { Alert } from "@/components/ui/Alert";
import { EmptyState, SectionTitle } from "@/components/ui/Basics";
import { Button } from "@/components/ui/Button";
import { LoadingState } from "@/components/ui/Spinner";
import { SelectField, TextField } from "@/components/ui/TextField";
import { ApiError, api, errorMessage } from "@/lib/api";
import { formatRelative } from "@/lib/format";
import type { Conversation, Page, Project } from "@/lib/types";
import { useApi } from "@/lib/useApi";

export function ConversationsPanel({ workspaceId }: { workspaceId: string }) {
  const { data, error, loading, reload } = useApi<Page<Conversation>>(`/workspaces/${workspaceId}/conversations?size=100`);
  const [starting, setStarting] = useState(false);

  return (
    <section aria-labelledby="conversations-title">
      <SectionTitle actions={!starting && <Button size="sm" onClick={() => setStarting(true)}>New conversation</Button>}>
        <span id="conversations-title">Your conversations</span>
      </SectionTitle>
      {starting && <StartConversation workspaceId={workspaceId} onCancel={() => setStarting(false)} />}
      {loading && <LoadingState label="Loading conversations…" />}
      {error ? <Alert onRetry={reload}>{errorMessage(error)}</Alert> : null}
      {data && data.content.length === 0 && !starting && (
        <EmptyState title="No conversations yet" action={<Button onClick={() => setStarting(true)}>Ask your first question</Button>}>
          Ask questions about your documents. Answers cite the passages they are based on.
        </EmptyState>
      )}
      {data && data.content.length > 0 && (
        <ul className="divide-y divide-border overflow-hidden rounded-lg border border-border bg-surface">
          {data.content.map((c) => (
            <li key={c.id}>
              <Link href={`/app/w/${workspaceId}/c/${c.id}`} className="flex items-center justify-between gap-4 px-5 py-4 hover:bg-surface-muted">
                <span className="truncate font-medium text-fg">{c.title ?? "Untitled conversation"}</span>
                <span className="shrink-0 text-xs text-fg-muted">{formatRelative(c.updatedAt)}</span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function StartConversation({ workspaceId, onCancel }: { workspaceId: string; onCancel: () => void }) {
  const router = useRouter();
  const projects = useApi<Page<Project>>(`/workspaces/${workspaceId}/projects?size=100`);
  const [title, setTitle] = useState("");
  const [projectId, setProjectId] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [saving, setSaving] = useState(false);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setSaving(true);
    setError(null);
    setFieldErrors({});
    try {
      const c = await api<Conversation>(`/workspaces/${workspaceId}/conversations`, {
        method: "POST",
        body: { title: title || null, projectId: projectId || null },
      });
      router.push(`/app/w/${workspaceId}/c/${c.id}`);
    } catch (err) {
      if (err instanceof ApiError && Object.keys(err.fieldErrors).length) setFieldErrors(err.fieldErrors);
      else setError(errorMessage(err));
      setSaving(false);
    }
  }

  return (
    <form onSubmit={onSubmit} className="mb-4 flex flex-col gap-4 rounded-lg border border-border bg-surface p-5" aria-label="New conversation">
      {error && <Alert>{error}</Alert>}
      <div className="grid gap-4 md:grid-cols-2">
        <TextField label="Title (optional)" hint="Defaults to your first question." maxLength={200} value={title} onChange={(e) => setTitle(e.target.value)} error={fieldErrors.title} />
        <SelectField label="Answer from" value={projectId} onChange={(e) => setProjectId(e.target.value)}>
          <option value="">All projects in this workspace</option>
          {projects.data?.content.map((p) => (
            <option key={p.id} value={p.id}>
              Only “{p.name}”
            </option>
          ))}
        </SelectField>
      </div>
      <div className="flex gap-2">
        <Button type="submit" loading={saving}>
          Start conversation
        </Button>
        <Button variant="ghost" onClick={onCancel} disabled={saving}>
          Cancel
        </Button>
      </div>
    </form>
  );
}
