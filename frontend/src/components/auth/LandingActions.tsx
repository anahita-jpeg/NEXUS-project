"use client";

/* Landing page calls to action. A signed-in visitor sees "Open Nexus" instead of the sign-in links. */
import Link from "next/link";
import { useAuth } from "@/components/app/AuthProvider";

const PRIMARY = "inline-flex h-11 items-center rounded-md bg-primary px-5 text-sm font-medium text-primary-fg hover:bg-primary-hover";
const SECONDARY = "inline-flex h-11 items-center rounded-md border border-border bg-surface px-5 text-sm font-medium text-fg hover:bg-surface-muted";

export function LandingActions() {
  const { status } = useAuth();
  if (status === "authenticated") {
    return (
      <div className="flex gap-3">
        <Link href="/app" className={PRIMARY}>
          Open Nexus
        </Link>
      </div>
    );
  }
  return (
    <div className="flex flex-wrap gap-3">
      <Link href="/register" className={PRIMARY}>
        Create an account
      </Link>
      <Link href="/login" className={SECONDARY}>
        Sign in
      </Link>
    </div>
  );
}
