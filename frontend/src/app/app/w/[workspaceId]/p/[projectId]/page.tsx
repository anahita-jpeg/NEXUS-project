/* /app/w/[workspaceId]/p/[projectId]: route params are read on the client, inside Suspense (Next.js 16). */
import { Suspense } from "react";
import { ProjectView } from "@/components/document/ProjectView";
import { LoadingState } from "@/components/ui/Spinner";

export default function ProjectPage() {
  return (
    <Suspense fallback={<LoadingState />}>
      <ProjectView />
    </Suspense>
  );
}
