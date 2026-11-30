"use client";

/*
 * Project page: header (name, rename, delete), the upload area and the documents table.
 * The documents list polls every 2 s while any document is still being processed, so statuses move from
 * "Queued" to "Ready" on their own. Polling stops when nothing is in progress.
 */
import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { useBreadcrumbs } from "@/components/app/AppShell";
import { Alert } from "@/components/ui/Alert";
import { PageHeader } from "@/components/ui/Basics";
import { Button } from "@/components/ui/Button";
import { ConfirmButton } from "@/components/ui/ConfirmButton";
import { RenameForm } from "@/components/ui/RenameForm";
import { LoadingState } from "@/components/ui/Spinner";
import { isActiveStatus } from "@/components/ui/StatusBadge";
import { api, errorMessage } from "@/lib/api";
import type { DocumentItem, Page, Project, Workspace } from "@/lib/types";
import { useApi } from "@/lib/useApi";
import { DocumentTable } from "./DocumentTable";
import { DocumentUploader } from "./DocumentUploader";

export function ProjectView() {
  const { workspaceId, projectId } = useParams<{ workspaceId: string; projectId: string }>();
  const router = useRouter();
  const ws = useApi<Workspace>(`/workspaces/${workspaceId}`);
  const project = useApi<Project>(`/projects/${projectId}`);
  const docs = useApi<Page<DocumentItem>>(`/projects/${projectId}/documents?size=100`, {
    pollMs: 2000,
    pollWhile: (p) => p.content.some((d) => isActiveStatus(d.status)),
  });
  const [renaming, setRenaming] = useState(false);
  const [deleteError, setDeleteError] = useState<string | null>(null);

  useBreadcrumbs([
    { label: "Workspaces", href: "/app" },
    { label: ws.data?.name ?? "…", href: `/app/w/${workspaceId}` },
    { label: project.data?.name ?? "…" },
  ]);

  if (project.loading) return <LoadingState label="Loading project…" />;
  if (project.error || !project.data) return <Alert onRetry={project.reload}>{errorMessage(project.error)}</Alert>;

  const p = project.data;
  const canEdit = ws.data ? ws.data.role !== "VIEWER" : false;
  return (
    <>
      <PageHeader
        title={p.name}
        description={p.description ?? "Upload documents to make them searchable and answerable."}
        actions={
          canEdit && (
            <>
              {!renaming && (
                <Button variant="secondary" size="sm" onClick={() => setRenaming(true)}>
                  Rename
                </Button>
              )}
              <ConfirmButton
                label="Delete project"
                confirmLabel="Delete project and documents"
                onConfirm={async () => {
                  try {
                    await api<void>(`/projects/${projectId}`, { method: "DELETE" });
                    router.replace(`/app/w/${workspaceId}`);
                  } catch (err) {
                    setDeleteError(errorMessage(err));
                  }
                }}
              />
            </>
          )
        }
      />
      {deleteError && <div className="mb-4"><Alert>{deleteError}</Alert></div>}
      {renaming && (
        <RenameForm
          label="Project name"
          initial={p.name}
          onCancel={() => setRenaming(false)}
          onSave={async (name) => {
            project.setData(await api<Project>(`/projects/${projectId}`, { method: "PATCH", body: { name, description: p.description } }));
            setRenaming(false);
          }}
        />
      )}
      {canEdit && <DocumentUploader projectId={projectId} onUploaded={docs.reload} />}
      <DocumentTable
        docs={docs.data?.content ?? null}
        loading={docs.loading}
        error={docs.error}
        reload={docs.reload}
        canEdit={canEdit}
      />
    </>
  );
}
