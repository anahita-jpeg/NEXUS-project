/*
 * Nexus landing page (Phase 2 foundation).
 *
 * At this stage it only states what Nexus is and shows live backend connectivity. Login, the
 * dashboard and the workspace screens replace it as Phases 4-11 deliver the matching APIs. No
 * button here leads to an unimplemented feature.
 */
import { BackendStatus } from "@/components/BackendStatus";

export default function Home() {
  return (
    <main className="mx-auto flex w-full max-w-2xl flex-1 flex-col justify-center gap-6 px-6 py-24">
      <h1 className="text-4xl font-semibold tracking-tight">Nexus</h1>
      <p className="text-lg leading-8 text-zinc-600 dark:text-zinc-400">
        Your personal knowledge and workflow platform: upload documents, search them by meaning, and
        ask questions answered with citations to your own sources.
      </p>
      <BackendStatus />
    </main>
  );
}
