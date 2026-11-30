/*
 * Layout for every signed-in page under /app: wraps them in the AppShell (header, breadcrumb, route guard).
 * The shell reads the current URL (usePathname, for the ?next= redirect), which on dynamic routes is only known at
 * request time. Next.js 16 therefore requires it inside a Suspense boundary, or the route cannot be prerendered.
 */
import { Suspense, type ReactNode } from "react";
import { AppShell } from "@/components/app/AppShell";
import { LoadingState } from "@/components/ui/Spinner";

export default function SignedInLayout({ children }: { children: ReactNode }) {
  return (
    <Suspense fallback={<LoadingState />}>
      <AppShell>{children}</AppShell>
    </Suspense>
  );
}
