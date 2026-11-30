"use client";

/*
 * One chat message. Assistant answers:
 *  - turn [n] markers into links that jump to citation n below the answer;
 *  - show a warning when the answer is not grounded (no supporting passage was found);
 *  - list their citations (document, page, section, excerpt). Citations are snapshots stored with the answer, so
 *    they still show after the source document is deleted ("source deleted" is then noted).
 * The text is rendered as plain text, never as HTML: model output is untrusted and must not be able to inject markup.
 */
import { Fragment, type ReactNode } from "react";
import { sourceLabel } from "@/lib/format";
import type { Message } from "@/lib/types";

function withCitationLinks(text: string, messageId: string, refs: Set<number>): ReactNode[] {
  const parts = text.split(/(\[\d{1,3}\])/g);
  return parts.map((part, i) => {
    const m = /^\[(\d{1,3})\]$/.exec(part);
    if (m && refs.has(Number(m[1]))) {
      return (
        <a key={i} href={`#cite-${messageId}-${m[1]}`} className="mx-0.5 rounded bg-primary-soft px-1 text-xs font-medium text-primary hover:underline">
          {m[1]}
        </a>
      );
    }
    return <Fragment key={i}>{part}</Fragment>;
  });
}

export function MessageBubble({ message }: { message: Message }) {
  if (message.role === "USER") {
    return (
      <div className="ml-auto max-w-[85%] rounded-lg bg-primary px-4 py-3 text-sm leading-6 whitespace-pre-wrap text-primary-fg">
        <span className="sr-only">You asked: </span>
        {message.content}
      </div>
    );
  }

  const refs = new Set(message.citations.map((c) => c.ref));
  return (
    <article className="rounded-lg border border-border bg-surface px-4 py-3" aria-label="Answer">
      {message.grounded === false && (
        <p className="mb-2 rounded-md bg-warning-soft px-3 py-2 text-xs text-warning">
          Not found in your documents. This answer is not backed by a source.
        </p>
      )}
      <div className="text-sm leading-6 whitespace-pre-wrap text-fg">{withCitationLinks(message.content, message.id, refs)}</div>
      {message.citations.length > 0 && (
        <div className="mt-3 border-t border-border pt-3">
          <p className="mb-2 text-xs font-medium tracking-wide text-fg-muted uppercase">Sources</p>
          <ol className="flex flex-col gap-2">
            {message.citations.map((c) => (
              <li key={c.ref} id={`cite-${message.id}-${c.ref}`} className="rounded-md bg-surface-muted px-3 py-2 text-xs">
                <p className="font-medium text-fg">
                  <span className="mr-1.5 text-primary">[{c.ref}]</span>
                  {sourceLabel(c.documentName, c.page, c.section)}
                  {c.documentId === null && <span className="ml-1.5 font-normal text-fg-muted">(source deleted)</span>}
                </p>
                <p className="mt-1 line-clamp-4 text-fg-muted">{c.snippet}</p>
              </li>
            ))}
          </ol>
        </div>
      )}
      {message.provider && message.citations.length > 0 && (
        <p className="mt-2 text-[11px] text-fg-muted">
          {message.provider === "extractive" ? "Quoted from your documents (extractive mode)" : `Answered by ${message.model}`}
        </p>
      )}
    </article>
  );
}
