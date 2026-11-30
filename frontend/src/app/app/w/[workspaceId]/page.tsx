/*
 * /app/w/[workspaceId]. The view reads the route param and ?tab= on the client, which Next.js 16 (Cache
 * Components) requires to be inside a Suspense boundary.
 */
import { Suspense } from "react";
import { WorkspaceView } from "@/components/workspace/WorkspaceView";
import { LoadingState } from "@/components/ui/Spinner";

export default function WorkspacePage() {
  return (
    <Suspense fallback={<LoadingState />}>
      <WorkspaceView />
    </Suspense>
  );
}
