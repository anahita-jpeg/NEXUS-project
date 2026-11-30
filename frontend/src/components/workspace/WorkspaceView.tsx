"use client";

/*
 * Workspace page: header (name, rename, delete) and four tabs: Projects, Search, Conversations, Jobs.
 *
 * The active tab lives in the URL (?tab=search), so a reload or a shared link opens the same tab, and the browser's
 * back button works. Actions are shown according to the caller's role (rename: EDITOR+, delete: OWNER), but the
 * backend enforces the same rules; hiding a button is only a convenience.
 */
import Link from "next/link";
import { useParams, useRouter, useSearchParams } from "next/navigation";
import { useState } from "react";
import { useBreadcrumbs } from "@/components/app/AppShell";
import { ConversationsPanel } from "@/components/conversation/ConversationsPanel";
import { JobsPanel } from "@/components/processing/JobsPanel";
import { SearchPanel } from "@/components/search/SearchPanel";
import { Alert } from "@/components/ui/Alert";
import { PageHeader } from "@/components/ui/Basics";
import { Button } from "@/components/ui/Button";
import { ConfirmButton } from "@/components/ui/ConfirmButton";
import { RenameForm } from "@/components/ui/RenameForm";
import { LoadingState } from "@/components/ui/Spinner";
import { api, errorMessage } from "@/lib/api";
import { roleLabel } from "@/lib/labels";
import type { Workspace } from "@/lib/types";
import { useApi } from "@/lib/useApi";
import { ProjectsPanel } from "./ProjectsPanel";

const TABS = [
  { id: "projects", label: "Projects" },
  { id: "search", label: "Search" },
  { id: "conversations", label: "Conversations" },
  { id: "jobs", label: "Processing jobs" },
] as const;
type TabId = (typeof TABS)[number]["id"];

export function WorkspaceView() {
  const { workspaceId } = useParams<{ workspaceId: string }>();
  const tabParam = useSearchParams().get("tab");
  const tab: TabId = TABS.some((t) => t.id === tabParam) ? (tabParam as TabId) : "projects";
  const router = useRouter();
  const { data: ws, error, loading, reload, setData } = useApi<Workspace>(`/workspaces/${workspaceId}`);
  const [renaming, setRenaming] = useState(false);
  const [deleteError, setDeleteError] = useState<string | null>(null);

  useBreadcrumbs([{ label: "Workspaces", href: "/app" }, { label: ws?.name ?? "…" }]);

  if (loading) return <LoadingState label="Loading workspace…" />;
  if (error || !ws) return <Alert onRetry={reload}>{errorMessage(error)}</Alert>;

  const canEdit = ws.role !== "VIEWER";
  return (
    <>
      <PageHeader
        title={ws.name}
        description={ws.description ?? `Your role: ${roleLabel(ws.role)}`}
        actions={
          <>
            {canEdit && !renaming && (
              <Button variant="secondary" size="sm" onClick={() => setRenaming(true)}>
                Rename
              </Button>
            )}
            {ws.role === "OWNER" && (
              <ConfirmButton
                label="Delete workspace"
                confirmLabel="Delete everything"
                onConfirm={async () => {
                  try {
                    await api<void>(`/workspaces/${workspaceId}`, { method: "DELETE" });
                    router.replace("/app");
                  } catch (err) {
                    setDeleteError(errorMessage(err));
                  }
                }}
              />
            )}
          </>
        }
      />
      {deleteError && <div className="mb-4"><Alert>{deleteError}</Alert></div>}
      {renaming && (
        <RenameForm
          label="Workspace name"
          initial={ws.name}
          onCancel={() => setRenaming(false)}
          onSave={async (name) => {
            setData(await api<Workspace>(`/workspaces/${workspaceId}`, { method: "PATCH", body: { name, description: ws.description } }));
            setRenaming(false);
          }}
        />
      )}
      <nav aria-label="Workspace sections" className="mb-6 border-b border-border">
        <ul className="-mb-px flex gap-1 overflow-x-auto">
          {TABS.map((t) => (
            <li key={t.id}>
              <Link
                href={`/app/w/${workspaceId}?tab=${t.id}`}
                aria-current={tab === t.id ? "page" : undefined}
                className={`inline-flex h-10 items-center whitespace-nowrap border-b-2 px-3 text-sm font-medium ${
                  tab === t.id ? "border-primary text-fg" : "border-transparent text-fg-muted hover:text-fg"
                }`}
              >
                {t.label}
              </Link>
            </li>
          ))}
        </ul>
      </nav>
      {tab === "projects" && <ProjectsPanel workspaceId={workspaceId} canEdit={canEdit} />}
      {tab === "search" && <SearchPanel workspaceId={workspaceId} />}
      {tab === "conversations" && <ConversationsPanel workspaceId={workspaceId} />}
      {tab === "jobs" && <JobsPanel workspaceId={workspaceId} canEdit={canEdit} />}
    </>
  );
}
