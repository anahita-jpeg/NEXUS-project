"use client";

/*
 * Frame of every signed-in page: header (logo, breadcrumb trail, user + log out) and the main content area.
 *
 * Also the client-side route guard: while the session is being restored it shows a loader; if there is no session
 * it redirects to /login?next=<current path>. This guard is for UX only. Real protection is the backend, which
 * rejects every API call without a valid token; a user who bypasses the guard sees empty, failing pages.
 *
 * Pages publish their breadcrumb trail with useBreadcrumbs([...]); the header renders it as a <nav>.
 */
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from "react";
import { Button } from "@/components/ui/Button";
import { LoadingState } from "@/components/ui/Spinner";
import { useAuth } from "./AuthProvider";

export interface Crumb {
  label: string;
  href?: string;
}

const CrumbContext = createContext<(crumbs: Crumb[]) => void>(() => {});

/** Called by a page to set the header's breadcrumb trail (re-run when the labels change). */
export function useBreadcrumbs(crumbs: Crumb[]) {
  const set = useContext(CrumbContext);
  const key = JSON.stringify(crumbs);
  useEffect(() => {
    set(JSON.parse(key) as Crumb[]);
  }, [key, set]);
}

export function AppShell({ children }: { children: ReactNode }) {
  const { status, user, logout } = useAuth();
  const router = useRouter();
  const pathname = usePathname();
  const [crumbs, setCrumbs] = useState<Crumb[]>([]);
  // Set when the user clicks "Log out": they should land on a plain /login, not be sent back to the page they
  // left after the next sign-in (which may be someone else's on a shared computer).
  const loggingOut = useRef(false);

  useEffect(() => {
    if (status === "anonymous") {
      router.replace(loggingOut.current ? "/login" : `/login?next=${encodeURIComponent(pathname)}`);
    }
  }, [status, router, pathname]);

  return (
    <div className="flex min-h-full flex-col">
      <header className="border-b border-border bg-surface">
        <div className="mx-auto flex h-14 w-full max-w-6xl items-center gap-4 px-4 sm:px-6">
          <Link href="/app" className="flex items-center gap-2 font-semibold text-fg">
            <span aria-hidden className="grid h-7 w-7 place-items-center rounded-md bg-primary text-sm text-primary-fg">N</span>
            Nexus
          </Link>
          <nav aria-label="Breadcrumb" className="min-w-0 flex-1">
            <ol className="flex min-w-0 items-center gap-1.5 text-sm text-fg-muted">
              {crumbs.map((c, i) => (
                <li key={`${c.label}-${i}`} className="flex min-w-0 items-center gap-1.5">
                  <span aria-hidden>/</span>
                  {c.href && i < crumbs.length - 1 ? (
                    <Link href={c.href} className="truncate hover:text-fg">
                      {c.label}
                    </Link>
                  ) : (
                    <span className="truncate text-fg" aria-current={i === crumbs.length - 1 ? "page" : undefined}>
                      {c.label}
                    </span>
                  )}
                </li>
              ))}
            </ol>
          </nav>
          {user && (
            <div className="flex items-center gap-3">
              <span className="hidden text-sm text-fg-muted sm:inline" title={user.email}>
                {user.displayName}
              </span>
              <Button
                variant="secondary"
                size="sm"
                onClick={() => {
                  loggingOut.current = true;
                  void logout();
                }}
              >
                Log out
              </Button>
            </div>
          )}
        </div>
      </header>
      <main className="mx-auto w-full max-w-6xl flex-1 px-4 py-8 sm:px-6">
        {status === "authenticated" ? (
          <CrumbContext.Provider value={setCrumbs}>{children}</CrumbContext.Provider>
        ) : (
          <LoadingState label={status === "loading" ? "Restoring your session…" : "Redirecting to sign in…"} />
        )}
      </main>
    </div>
  );
}
