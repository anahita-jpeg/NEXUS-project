/*
 * /login. The form reads ?next= (useSearchParams), which Next.js requires to sit inside a Suspense boundary.
 */
import type { Metadata } from "next";
import { Suspense } from "react";
import { LoginForm } from "@/components/auth/AuthForms";
import { LoadingState } from "@/components/ui/Spinner";

export const metadata: Metadata = { title: "Sign in" };

export default function LoginPage() {
  return (
    <Suspense fallback={<LoadingState />}>
      <LoginForm />
    </Suspense>
  );
}
