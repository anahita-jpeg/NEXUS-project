"use client";

/*
 * Shows whether the browser can reach the Spring Boot backend through the Next.js proxy (public endpoint, no
 * login needed). Used on the landing page as a quick health signal for local development.
 */
import { useEffect, useState } from "react";
import { api, errorMessage } from "@/lib/api";

interface SystemInfo {
  name: string;
  version: string;
  serverTime: string;
}

type State = { kind: "loading" } | { kind: "ok"; info: SystemInfo } | { kind: "error"; message: string };

export function BackendStatus() {
  const [state, setState] = useState<State>({ kind: "loading" });

  useEffect(() => {
    const controller = new AbortController();
    api<SystemInfo>("/system/info", { signal: controller.signal })
      .then((info) => setState({ kind: "ok", info }))
      .catch((error: unknown) => {
        if (!controller.signal.aborted) setState({ kind: "error", message: errorMessage(error) });
      });
    return () => controller.abort();
  }, []);

  if (state.kind === "loading") {
    return <p className="text-xs text-fg-muted" role="status">Checking backend…</p>;
  }
  if (state.kind === "error") {
    return <p className="text-xs text-danger" role="alert">Backend unreachable: {state.message}</p>;
  }
  return (
    <p className="flex items-center gap-2 text-xs text-fg-muted" role="status">
      <span aria-hidden className="h-2 w-2 rounded-full bg-success" />
      Backend online · {state.info.name} {state.info.version}
    </p>
  );
}
