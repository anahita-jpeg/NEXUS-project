"use client";

/*
 * Upload area: drag-and-drop or file picker, several files at once, uploaded one after another (sequential uploads
 * keep the laptop's backend and AI service from being flooded).
 *
 * The browser checks extension and size first, purely so the user gets instant feedback. The backend re-checks
 * everything, including the real file content, and its answer (415 wrong type, 413 too large, 409 duplicate) is
 * shown per file.
 */
import { useRef, useState, type DragEvent } from "react";
import { Button } from "@/components/ui/Button";
import { api, errorMessage } from "@/lib/api";
import { formatBytes } from "@/lib/format";
import type { DocumentItem } from "@/lib/types";

const ACCEPT = [".pdf", ".docx", ".txt", ".md", ".markdown"];
const MAX_BYTES = 20 * 1024 * 1024;

interface UploadResult {
  name: string;
  ok: boolean;
  message: string;
}

function precheck(file: File): string | null {
  const ext = file.name.slice(file.name.lastIndexOf(".")).toLowerCase();
  if (!ACCEPT.includes(ext)) return "Unsupported type. Use PDF, DOCX, TXT or Markdown.";
  if (file.size === 0) return "The file is empty.";
  if (file.size > MAX_BYTES) return `Too large (${formatBytes(file.size)}). The limit is 20 MB.`;
  return null;
}

export function DocumentUploader({ projectId, onUploaded }: { projectId: string; onUploaded: () => void }) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [dragging, setDragging] = useState(false);
  const [busy, setBusy] = useState<string | null>(null);
  const [results, setResults] = useState<UploadResult[]>([]);

  async function uploadAll(files: File[]) {
    const out: UploadResult[] = [];
    for (const file of files) {
      const problem = precheck(file);
      if (problem) {
        out.push({ name: file.name, ok: false, message: problem });
        continue;
      }
      setBusy(file.name);
      try {
        const form = new FormData();
        form.append("file", file);
        await api<DocumentItem>(`/projects/${projectId}/documents`, { method: "POST", body: form });
        out.push({ name: file.name, ok: true, message: "Uploaded, processing has started." });
        onUploaded();
      } catch (err) {
        out.push({ name: file.name, ok: false, message: errorMessage(err) });
      }
    }
    setBusy(null);
    setResults(out);
  }

  function onDrop(e: DragEvent) {
    e.preventDefault();
    setDragging(false);
    if (busy) return;
    uploadAll(Array.from(e.dataTransfer.files));
  }

  return (
    <section aria-label="Upload documents" className="mb-6">
      <div
        onDragOver={(e) => {
          e.preventDefault();
          setDragging(true);
        }}
        onDragLeave={() => setDragging(false)}
        onDrop={onDrop}
        className={`flex flex-col items-center justify-center gap-3 rounded-lg border-2 border-dashed px-6 py-8 text-center transition-colors ${
          dragging ? "border-primary bg-primary-soft" : "border-border bg-surface"
        }`}
      >
        <p className="text-sm font-medium text-fg">{busy ? `Uploading ${busy}…` : "Drop files here to upload"}</p>
        <p className="text-xs text-fg-muted">PDF, DOCX, TXT or Markdown · up to 20 MB each</p>
        <Button variant="secondary" size="sm" loading={busy !== null} onClick={() => inputRef.current?.click()}>
          Choose files
        </Button>
        <input
          ref={inputRef}
          type="file"
          multiple
          accept={ACCEPT.join(",")}
          className="sr-only"
          aria-label="Choose files to upload"
          tabIndex={-1}
          onChange={(e) => {
            const files = Array.from(e.target.files ?? []);
            e.target.value = ""; // allow picking the same file again
            if (files.length) uploadAll(files);
          }}
        />
      </div>
      {results.length > 0 && (
        <ul className="mt-3 flex flex-col gap-1 text-sm" aria-live="polite">
          {results.map((r, i) => (
            <li key={`${r.name}-${i}`} className={r.ok ? "text-success" : "text-danger"}>
              <span className="font-medium">{r.name}</span>: {r.message}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
