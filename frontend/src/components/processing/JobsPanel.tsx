"use client";

/*
 * Processing-job monitor for the workspace: every background job with its state, attempts, duration and last
 * error, filterable by state. Failed jobs can be retried (EDITOR+). While any job is queued or running, the list
 * refreshes itself every 3 seconds, and it stops polling once everything has settled.
 */
import { useState } from "react";
import { Alert } from "@/components/ui/Alert";
import { EmptyState } from "@/components/ui/Basics";
import { Button } from "@/components/ui/Button";
import { LoadingState } from "@/components/ui/Spinner";
import { StatusBadge } from "@/components/ui/StatusBadge";
import { SelectField } from "@/components/ui/TextField";
import { api, errorMessage } from "@/lib/api";
import { formatDuration, formatRelative } from "@/lib/format";
import type { Job, Page } from "@/lib/types";
import { useApi } from "@/lib/useApi";

const STATES = ["", "QUEUED", "RUNNING", "SUCCEEDED", "FAILED"] as const;

export function JobsPanel({ workspaceId, canEdit }: { workspaceId: string; canEdit: boolean }) {
  const [state, setState] = useState("");
  const { data, error, loading, reload } = useApi<Page<Job>>(
    `/workspaces/${workspaceId}/jobs?size=50${state ? `&state=${state}` : ""}`,
    { pollMs: 3000, pollWhile: (p) => p.content.some((j) => j.state === "QUEUED" || j.state === "RUNNING") },
  );
  const [actionError, setActionError] = useState<string | null>(null);
  const [retrying, setRetrying] = useState<string | null>(null);

  async function retry(job: Job) {
    setRetrying(job.id);
    setActionError(null);
    try {
      await api(`/documents/${job.documentId}/retry`, { method: "POST" });
      reload();
    } catch (err) {
      setActionError(errorMessage(err));
    } finally {
      setRetrying(null);
    }
  }

  return (
    <section aria-label="Processing jobs">
      <div className="mb-4 flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <p className="max-w-xl text-sm text-fg-muted">
          Every upload is processed in the background: text extraction, splitting into passages, embeddings and indexing.
          Temporary failures are retried automatically.
        </p>
        <SelectField label="Show" className="sm:w-48" value={state} onChange={(e) => setState(e.target.value)}>
          {STATES.map((s) => (
            <option key={s} value={s}>
              {s ? s.charAt(0) + s.slice(1).toLowerCase() : "All jobs"}
            </option>
          ))}
        </SelectField>
      </div>
      {actionError && <div className="mb-4"><Alert>{actionError}</Alert></div>}
      {loading && <LoadingState label="Loading jobs…" />}
      {error ? <Alert onRetry={reload}>{errorMessage(error)}</Alert> : null}
      {data && data.content.length === 0 && (
        <EmptyState title={state ? "No jobs in this state" : "No processing jobs yet"}>Jobs appear here when you upload documents.</EmptyState>
      )}
      {data && data.content.length > 0 && (
        <div className="overflow-x-auto rounded-lg border border-border bg-surface">
          <table className="w-full min-w-[720px] text-left text-sm">
            <thead className="border-b border-border text-xs uppercase tracking-wide text-fg-muted">
              <tr>
                <th scope="col" className="px-4 py-3 font-medium">Document</th>
                <th scope="col" className="px-4 py-3 font-medium">State</th>
                <th scope="col" className="px-4 py-3 font-medium">Attempts</th>
                <th scope="col" className="px-4 py-3 font-medium">Duration</th>
                <th scope="col" className="px-4 py-3 font-medium">Created</th>
                <th scope="col" className="px-4 py-3 font-medium"><span className="sr-only">Actions</span></th>
              </tr>
            </thead>
            <tbody className="divide-y divide-border">
              {data.content.map((j) => (
                <tr key={j.id} className="align-top">
                  <td className="px-4 py-3">
                    <span className="block font-medium text-fg">{j.documentName ?? "Deleted document"}</span>
                    {j.kind === "REINDEX" && <span className="text-xs text-fg-muted">Re-index</span>}
                    {j.lastError && <span className="mt-1 block max-w-md text-xs text-danger">{j.lastError}</span>}
                  </td>
                  <td className="px-4 py-3"><StatusBadge status={j.state} /></td>
                  <td className="px-4 py-3 text-fg-muted">{j.attempts} / {j.maxAttempts}</td>
                  <td className="px-4 py-3 text-fg-muted">{formatDuration(j.durationMs)}</td>
                  <td className="px-4 py-3 text-fg-muted">{formatRelative(j.createdAt)}</td>
                  <td className="px-4 py-3 text-right">
                    {canEdit && j.retryable && j.documentName && (
                      <Button size="sm" variant="secondary" loading={retrying === j.id} onClick={() => retry(j)}>
                        Retry
                      </Button>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
