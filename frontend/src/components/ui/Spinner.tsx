/*
 * Loading indicator. `Spinner` is decorative (aria-hidden); `LoadingState` is the accessible version for a region
 * that is waiting on data: it announces its text through role="status".
 */
export function Spinner({ size = "md" }: { size?: "sm" | "md" }) {
  const dims = size === "sm" ? "h-4 w-4 border-2" : "h-6 w-6 border-2";
  return <span aria-hidden className={`inline-block ${dims} animate-spin rounded-full border-current border-t-transparent`} />;
}

export function LoadingState({ label = "Loading…" }: { label?: string }) {
  return (
    <div role="status" className="flex items-center justify-center gap-3 py-12 text-sm text-fg-muted">
      <Spinner />
      <span>{label}</span>
    </div>
  );
}
