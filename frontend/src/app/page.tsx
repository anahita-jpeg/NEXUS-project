/*
 * Public landing page: what Nexus does, the way in (sign in / create account) and a backend health signal.
 * A visitor who is already signed in is sent straight to the dashboard by LandingActions.
 */
import { BackendStatus } from "@/components/BackendStatus";
import { LandingActions } from "@/components/auth/LandingActions";

const FEATURES = [
  { title: "Upload anything", text: "PDF, Word, text and Markdown files are extracted and indexed in the background." },
  { title: "Search by meaning", text: "Find passages that answer your question even when they use different words." },
  { title: "Answers with sources", text: "Ask questions and get answers that cite the exact document and page." },
];

export default function Home() {
  return (
    <main className="mx-auto flex w-full max-w-4xl flex-1 flex-col justify-center gap-10 px-6 py-20">
      <div className="flex items-center gap-2 text-lg font-semibold text-fg">
        <span aria-hidden className="grid h-8 w-8 place-items-center rounded-md bg-primary text-primary-fg">N</span>
        Nexus
      </div>
      <div className="flex flex-col gap-4">
        <h1 className="max-w-2xl text-4xl font-semibold tracking-tight text-fg sm:text-5xl">Your personal knowledge base, with answers you can trust.</h1>
        <p className="max-w-2xl text-lg leading-8 text-fg-muted">
          Organise documents into workspaces and projects, search them semantically, and ask questions answered only from
          your own sources, with citations.
        </p>
      </div>
      <LandingActions />
      <ul className="grid gap-4 md:grid-cols-3">
        {FEATURES.map((f) => (
          <li key={f.title} className="rounded-lg border border-border bg-surface p-5">
            <p className="font-medium text-fg">{f.title}</p>
            <p className="mt-1 text-sm text-fg-muted">{f.text}</p>
          </li>
        ))}
      </ul>
      <BackendStatus />
    </main>
  );
}
