/*
 * Shows a document or job state as a coloured pill with a human label. Pipeline stages (EXTRACTING, CHUNKING...)
 * read as "Processing · extracting text" rather than raw enum names, and active states pulse to show work is ongoing.
 */
const DOC_LABELS: Record<string, string> = {
  UPLOADED: "Uploaded",
  QUEUED: "Queued",
  PROCESSING: "Processing",
  EXTRACTING: "Extracting text",
  CHUNKING: "Splitting into passages",
  EMBEDDING: "Creating embeddings",
  INDEXING: "Indexing",
  COMPLETED: "Ready",
  FAILED: "Failed",
  // job states
  RUNNING: "Running",
  SUCCEEDED: "Succeeded",
};

const ACTIVE = new Set(["QUEUED", "PROCESSING", "EXTRACTING", "CHUNKING", "EMBEDDING", "INDEXING", "RUNNING", "UPLOADED"]);

export function isActiveStatus(status: string) {
  return ACTIVE.has(status);
}

export function StatusBadge({ status }: { status: string }) {
  const tone =
    status === "COMPLETED" || status === "SUCCEEDED"
      ? "bg-success-soft text-success"
      : status === "FAILED"
        ? "bg-danger-soft text-danger"
        : "bg-primary-soft text-primary";
  return (
    <span className={`inline-flex items-center gap-1.5 whitespace-nowrap rounded-full px-2.5 py-0.5 text-xs font-medium ${tone}`}>
      {ACTIVE.has(status) && <span aria-hidden className="h-1.5 w-1.5 animate-pulse rounded-full bg-current" />}
      {DOC_LABELS[status] ?? status}
    </span>
  );
}
