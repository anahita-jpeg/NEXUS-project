"use client";

/*
 * Chat page: the conversation's messages and an ask box.
 *
 * Sending: the question is shown immediately as "pending". On success, the stored question and answer from the
 * server replace it. On failure (e.g. 503, answer service down), nothing was saved on the server, so the pending
 * bubble is removed, the text goes back into the box, and the error explains it can be retried.
 * Answers render [n] markers as links to the matching citation below the answer; an answer the backend marked
 * as not grounded carries a visible notice instead of looking authoritative.
 */
import { useParams, useRouter } from "next/navigation";
import { useEffect, useRef, useState, type FormEvent, type KeyboardEvent } from "react";
import { useBreadcrumbs } from "@/components/app/AppShell";
import { Alert } from "@/components/ui/Alert";
import { EmptyState, PageHeader } from "@/components/ui/Basics";
import { Button } from "@/components/ui/Button";
import { ConfirmButton } from "@/components/ui/ConfirmButton";
import { RenameForm } from "@/components/ui/RenameForm";
import { LoadingState } from "@/components/ui/Spinner";
import { TextArea } from "@/components/ui/TextField";
import { api, errorMessage } from "@/lib/api";
import type { Conversation, Message, Workspace } from "@/lib/types";
import { useApi } from "@/lib/useApi";
import { MessageBubble } from "./MessageBubble";

interface Detail {
  conversation: Conversation;
  messages: Message[];
}

export function ChatView() {
  const { workspaceId, conversationId } = useParams<{ workspaceId: string; conversationId: string }>();
  const router = useRouter();
  const ws = useApi<Workspace>(`/workspaces/${workspaceId}`);
  const { data, error, loading, reload, setData } = useApi<Detail>(`/conversations/${conversationId}`);
  const [question, setQuestion] = useState("");
  const [pending, setPending] = useState<string | null>(null);
  const [sendError, setSendError] = useState<string | null>(null);
  const [renaming, setRenaming] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const endRef = useRef<HTMLDivElement>(null);

  const title = data?.conversation.title ?? "New conversation";
  useBreadcrumbs([
    { label: "Workspaces", href: "/app" },
    { label: ws.data?.name ?? "…", href: `/app/w/${workspaceId}?tab=conversations` },
    { label: title },
  ]);

  useEffect(() => {
    endRef.current?.scrollIntoView({ behavior: "smooth", block: "end" });
  }, [data?.messages.length, pending]);

  async function send(e?: FormEvent) {
    e?.preventDefault();
    const text = question.trim();
    if (!text || pending) return;
    setPending(text);
    setQuestion("");
    setSendError(null);
    try {
      const ex = await api<{ question: Message; answer: Message }>(`/conversations/${conversationId}/messages`, {
        method: "POST",
        body: { content: text },
      });
      setData((d) =>
        d
          ? {
              conversation: { ...d.conversation, title: d.conversation.title ?? text.slice(0, 80) },
              messages: [...d.messages, ex.question, ex.answer],
            }
          : d,
      );
    } catch (err) {
      setQuestion(text);
      setSendError(errorMessage(err));
    } finally {
      setPending(null);
    }
  }

  function onKeyDown(e: KeyboardEvent<HTMLTextAreaElement>) {
    // Enter sends; Shift+Enter inserts a new line.
    if (e.key === "Enter" && !e.shiftKey) {
      e.preventDefault();
      send();
    }
  }

  if (loading) return <LoadingState label="Loading conversation…" />;
  if (error || !data) return <Alert onRetry={reload}>{errorMessage(error)}</Alert>;

  return (
    <div className="mx-auto flex max-w-3xl flex-col">
      <PageHeader
        title={title}
        description={data.conversation.projectId ? "Answers come from one project only." : "Answers come from all projects in this workspace."}
        actions={
          <>
            {!renaming && (
              <Button variant="secondary" size="sm" onClick={() => setRenaming(true)}>
                Rename
              </Button>
            )}
            <ConfirmButton
              label="Delete"
              onConfirm={async () => {
                try {
                  await api<void>(`/conversations/${conversationId}`, { method: "DELETE" });
                  router.replace(`/app/w/${workspaceId}?tab=conversations`);
                } catch (err) {
                  setActionError(errorMessage(err));
                }
              }}
            />
          </>
        }
      />
      {actionError && <div className="mb-4"><Alert>{actionError}</Alert></div>}
      {renaming && (
        <RenameForm
          label="Conversation title"
          maxLength={200}
          initial={data.conversation.title ?? ""}
          onCancel={() => setRenaming(false)}
          onSave={async (t) => {
            const c = await api<Conversation>(`/conversations/${conversationId}`, { method: "PATCH", body: { title: t } });
            setData((d) => (d ? { ...d, conversation: c } : d));
            setRenaming(false);
          }}
        />
      )}

      <ol className="flex flex-col gap-4" aria-label="Messages" aria-live="polite">
        {data.messages.length === 0 && !pending && (
          <li>
            <EmptyState title="Ask a question about your documents">
              Answers are built only from passages in your documents, with numbered citations. If the documents do not
              contain the answer, Nexus will say so instead of guessing.
            </EmptyState>
          </li>
        )}
        {data.messages.map((m) => (
          <li key={m.id}>
            <MessageBubble message={m} />
          </li>
        ))}
        {pending && (
          <li>
            <MessageBubble message={{ id: "pending", role: "USER", content: pending, grounded: null, provider: null, model: null, createdAt: new Date().toISOString(), citations: [] }} />
            <p role="status" className="mt-3 flex items-center gap-2 text-sm text-fg-muted">
              <span aria-hidden className="h-2 w-2 animate-pulse rounded-full bg-primary" />
              Searching your documents and writing an answer…
            </p>
          </li>
        )}
      </ol>
      <div ref={endRef} />

      <form onSubmit={send} className="sticky bottom-0 mt-6 flex flex-col gap-3 border-t border-border bg-bg pt-4 pb-2">
        {sendError && <Alert>{sendError} Your question was not saved; you can send it again.</Alert>}
        <TextArea
          label="Your question"
          placeholder="Ask about your documents…"
          maxLength={2000}
          rows={2}
          value={question}
          onChange={(e) => setQuestion(e.target.value)}
          onKeyDown={onKeyDown}
          disabled={pending !== null}
          hint="Enter to send, Shift+Enter for a new line."
        />
        <div className="flex justify-end">
          <Button type="submit" loading={pending !== null} disabled={!question.trim()}>
            Ask
          </Button>
        </div>
      </form>
    </div>
  );
}
