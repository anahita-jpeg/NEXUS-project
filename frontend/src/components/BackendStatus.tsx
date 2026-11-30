"use client";

/*
 * Shows whether the browser can reach the Spring Boot backend through the Next.js proxy.
 *
 * This is a client component ("use client") because it runs in the browser: it proves the real
 * browser -> Next.js -> Spring Boot path, rather than a server-to-server call. It has explicit
 * loading, success and error states: the pattern every data-fetching view in Nexus will follow.
 */
import { useEffect, useState } from "react";
import { apiGet, type SystemInfo } from "@/lib/api";

type State =
  | { kind: "loading" }
  | { kind: "ok"; info: SystemInfo }
  | { kind: "error"; message: string };

export function BackendStatus() {
  const [state, setState] = useState<State>({ kind: "loading" });

  useEffect(() => {
    // AbortController cancels the request if the component unmounts before it finishes.
    const controller = new AbortController();
    apiGet<SystemInfo>("/system/info", { signal: controller.signal })
      .then((info) => setState({ kind: "ok", info }))
      .catch((error: unknown) => {
        if (controller.signal.aborted) return;
        setState({ kind: "error", message: error instanceof Error ? error.message : "Unknown error" });
      });
    return () => controller.abort();
  }, []);

  if (state.kind === "loading") {
    return <p className="text-sm text-zinc-500" role="status">Checking backend…</p>;
  }
  if (state.kind === "error") {
    return (
      <p className="text-sm text-red-600 dark:text-red-400" role="alert">
        Backend unreachable: {state.message}. Is it running on port 8080?
      </p>
    );
  }
  return (
    <p className="text-sm text-emerald-700 dark:text-emerald-400" role="status">
      Connected to {state.info.name} backend {state.info.version} (server time{" "}
      {new Date(state.info.serverTime).toLocaleTimeString()})
    </p>
  );
}
