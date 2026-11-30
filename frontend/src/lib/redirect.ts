/*
 * Open-redirect guard for ?next= after sign-in. Only same-site paths are accepted: "/app/w/1" yes, but
 * "//evil.com", "https://evil.com" or "/\\evil.com" (which some browsers normalise to "//evil.com") are not, so a
 * crafted login link cannot send the user to another site after they authenticate.
 */
export function safeNext(next: string | null | undefined, fallback = "/app"): string {
  if (!next || !next.startsWith("/") || next.startsWith("//") || next.startsWith("/\\")) {
    return fallback;
  }
  return next;
}
