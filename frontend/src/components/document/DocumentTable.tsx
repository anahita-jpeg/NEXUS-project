"use client";

/*
 * Documents of a project as a table: name, type, size, live status, passages, and the actions the status allows:
 * Download (always), Retry (FAILED), Re-index (COMPLETED), Delete (with confirmation). A failed document shows the
 * reason the pipeline gave, e.g. "No extractable text was found (it may be a scanned PDF…)".
 */
import { useState } from "react";
import { Alert } from "@/components/ui/Alert";
import { EmptyState, SectionTitle } from "@/components/ui/Basics";
import { Button } from "@/components/ui/Button";
import { ConfirmButton } from "@/components/ui/ConfirmButton";
import { LoadingState } from "@/components/ui/Spinner";
import { StatusBadge } from "@/components/ui/StatusBadge";
import { api, downloadFile, errorMessage } from "@/lib/api";
import { formatBytes, formatRelative } from "@/lib/format";
import { fileTypeLabel } from "@/lib/labels";
import type { DocumentItem } from "@/lib/types";

export function DocumentTable({ docs, loading, error, reload, canEdit }: {
  docs: DocumentItem[] | null;
  loading: boolean;
  error: unknown;
  reload: () => void;
  canEdit: boolean;
}) {
  const [actionError, setActionError] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);

  async function act(key: string, fn: () => Promise<unknown>) {
    setBusy(key);
    setActionError(null);
    try {
      await fn();
      reload();
    } catch (err) {
      setActionError(errorMessage(err));
    } finally {
      setBusy(null);
    }
  }

  return (
    <section aria-labelledby="documents-title">
      <SectionTitle>
        <span id="documents-title">Documents</span>
      </SectionTitle>
      {actionError && <div className="mb-3"><Alert>{actionError}</Alert></div>}
      {loading && <LoadingState label="Loading documents…" />}
      {error ? <Alert onRetry={reload}>{errorMessage(error)}</Alert> : null}
      {docs && docs.length === 0 && (
        <EmptyState title="No documents yet">{canEdit ? "Upload a file above to get started." : "Nothing has been uploaded to this project yet."}</EmptyState>
      )}
      {docs && docs.length > 0 && (
        <div className="overflow-x-auto rounded-lg border border-border bg-surface">
          <table className="w-full min-w-[760px] text-left text-sm">
            <thead className="border-b border-border text-xs uppercase tracking-wide text-fg-muted">
              <tr>
                <th scope="col" className="px-4 py-3 font-medium">Name</th>
                <th scope="col" className="px-4 py-3 font-medium">Status</th>
                <th scope="col" className="px-4 py-3 font-medium">Size</th>
                <th scope="col" className="px-4 py-3 font-medium">Passages</th>
                <th scope="col" className="px-4 py-3 font-medium">Uploaded</th>
                <th scope="col" className="px-4 py-3 font-medium"><span className="sr-only">Actions</span></th>
              </tr>
            </thead>
            <tbody className="divide-y divide-border">
              {docs.map((d) => (
                <tr key={d.id} className="align-top">
                  <td className="px-4 py-3">
                    <span className="block font-medium text-fg">{d.filename}</span>
                    <span className="text-xs text-fg-muted">
                      {fileTypeLabel(d.fileType)}
                      {d.pageCount !== null && ` · ${d.pageCount} page${d.pageCount === 1 ? "" : "s"}`}
                    </span>
                    {d.status === "FAILED" && d.errorMessage && <span className="mt-1 block max-w-sm text-xs text-danger">{d.errorMessage}</span>}
                  </td>
                  <td className="px-4 py-3"><StatusBadge status={d.status} /></td>
                  <td className="px-4 py-3 text-fg-muted">{formatBytes(d.sizeBytes)}</td>
                  <td className="px-4 py-3 text-fg-muted">{d.status === "COMPLETED" ? d.chunkCount : "—"}</td>
                  <td className="px-4 py-3 text-fg-muted">{formatRelative(d.createdAt)}</td>
                  <td className="px-4 py-3">
                    <div className="flex flex-wrap justify-end gap-1">
                      <Button size="sm" variant="ghost" loading={busy === `dl-${d.id}`} onClick={() => act(`dl-${d.id}`, () => downloadFile(`/documents/${d.id}/content`, d.filename))}>
                        Download
                      </Button>
                      {canEdit && d.status === "FAILED" && (
                        <Button size="sm" variant="secondary" loading={busy === `retry-${d.id}`} onClick={() => act(`retry-${d.id}`, () => api(`/documents/${d.id}/retry`, { method: "POST" }))}>
                          Retry
                        </Button>
                      )}
                      {canEdit && d.status === "COMPLETED" && (
                        <Button size="sm" variant="ghost" loading={busy === `re-${d.id}`} onClick={() => act(`re-${d.id}`, () => api(`/documents/${d.id}/reindex`, { method: "POST" }))}>
                          Re-index
                        </Button>
                      )}
                      {canEdit && (
                        <ConfirmButton label="Delete" onConfirm={() => act(`del-${d.id}`, () => api(`/documents/${d.id}`, { method: "DELETE" }))} />
                      )}
                    </div>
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
