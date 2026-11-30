"use client";

/*
 * Semantic search over the workspace. Results are passages ranked by meaning similarity, with the document, page
 * and section they come from. The score is shown as a percentage, because a raw cosine value means nothing to users.
 * An optional project filter narrows the search; the backend verifies the project belongs to the workspace.
 */
import { useState, type FormEvent } from "react";
import { Alert } from "@/components/ui/Alert";
import { EmptyState } from "@/components/ui/Basics";
import { Button } from "@/components/ui/Button";
import { SelectField, TextField } from "@/components/ui/TextField";
import { api, errorMessage } from "@/lib/api";
import { sourceLabel } from "@/lib/format";
import type { Page, Project, SearchResult } from "@/lib/types";
import { useApi } from "@/lib/useApi";

export function SearchPanel({ workspaceId }: { workspaceId: string }) {
  const projects = useApi<Page<Project>>(`/workspaces/${workspaceId}/projects?size=100`);
  const [query, setQuery] = useState("");
  const [projectId, setProjectId] = useState("");
  const [results, setResults] = useState<SearchResult[] | null>(null);
  const [searchedFor, setSearchedFor] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [searching, setSearching] = useState(false);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    if (!query.trim()) return;
    setSearching(true);
    setError(null);
    try {
      const res = await api<{ results: SearchResult[] }>(`/workspaces/${workspaceId}/search`, {
        method: "POST",
        body: { query, limit: 10, ...(projectId ? { projectIds: [projectId] } : {}) },
      });
      setResults(res.results);
      setSearchedFor(query);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setSearching(false);
    }
  }

  return (
    <section aria-label="Search">
      <form onSubmit={onSubmit} className="mb-6 flex flex-col gap-3 rounded-lg border border-border bg-surface p-5 md:flex-row md:items-end" role="search">
        <TextField
          label="Search your documents"
          className="flex-1"
          placeholder="e.g. Why was hiring paused?"
          maxLength={1000}
          value={query}
          onChange={(e) => setQuery(e.target.value)}
        />
        <SelectField label="Project" className="md:w-56" value={projectId} onChange={(e) => setProjectId(e.target.value)}>
          <option value="">All projects</option>
          {projects.data?.content.map((p) => (
            <option key={p.id} value={p.id}>
              {p.name}
            </option>
          ))}
        </SelectField>
        <Button type="submit" loading={searching} disabled={!query.trim()}>
          Search
        </Button>
      </form>
      {error && <Alert>{error}</Alert>}
      {results && results.length === 0 && (
        <EmptyState title={`No passages match “${searchedFor}”`}>
          Try different wording, or check that your documents have finished processing.
        </EmptyState>
      )}
      {results && results.length > 0 && (
        <ol className="flex flex-col gap-3" aria-label={`Results for ${searchedFor}`}>
          {results.map((r) => (
            <li key={r.chunkId} className="rounded-lg border border-border bg-surface p-4">
              <div className="mb-2 flex items-center justify-between gap-3 text-xs text-fg-muted">
                <span className="truncate font-medium text-fg">{sourceLabel(r.filename, r.page, r.section)}</span>
                <span className="shrink-0" title="Similarity to your query">{Math.round(r.score * 100)}% match</span>
              </div>
              <p className="whitespace-pre-line text-sm leading-6 text-fg">{r.text}</p>
            </li>
          ))}
        </ol>
      )}
      {!results && !error && (
        <p className="text-sm text-fg-muted">
          Search finds passages by meaning, not just matching words. Only documents that have finished processing are searchable.
        </p>
      )}
    </section>
  );
}
