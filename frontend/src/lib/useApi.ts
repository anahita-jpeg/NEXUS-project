"use client";

/*
 * Data-loading hook: GETs a backend path and exposes { data, error, loading, reload, setData }.
 *
 * - The result is stored together with the path it belongs to. `loading` is DERIVED ("no result for the current
 *   path yet") rather than set inside the effect, which avoids extra renders. It also means a background reload or
 *   poll of the same path keeps showing the current data instead of flashing a spinner.
 * - Cancels the request when the component unmounts or the path changes (AbortController), so a slow old response
 *   can never overwrite newer data.
 * - `pollMs` + `pollWhile` re-fetch periodically while a condition holds (documents still processing) and stop
 *   by themselves once it is false, so finished pages do not keep hitting the backend.
 * Deliberately tiny instead of a data-fetching library: a handful of screens, no shared cache needed.
 */
import { useCallback, useEffect, useRef, useState } from "react";
import { api } from "./api";

interface Result<T> {
  path: string;
  data: T | null;
  error: unknown;
}

export function useApi<T>(path: string | null, options: { pollMs?: number; pollWhile?: (data: T) => boolean } = {}) {
  const [result, setResult] = useState<Result<T> | null>(null);
  const [tick, setTick] = useState(0);
  const optionsRef = useRef(options);

  useEffect(() => {
    optionsRef.current = options;
  });

  const reload = useCallback(() => setTick((t) => t + 1), []);

  useEffect(() => {
    if (path === null) return;
    const controller = new AbortController();
    let timer: ReturnType<typeof setTimeout> | undefined;
    api<T>(path, { signal: controller.signal })
      .then((data) => {
        setResult({ path, data, error: null });
        const { pollMs, pollWhile } = optionsRef.current;
        if (pollMs && pollWhile?.(data)) {
          timer = setTimeout(() => setTick((t) => t + 1), pollMs);
        }
      })
      .catch((error) => {
        if (!controller.signal.aborted) setResult((prev) => ({ path, data: prev?.path === path ? prev.data : null, error }));
      });
    return () => {
      controller.abort();
      if (timer) clearTimeout(timer);
    };
  }, [path, tick]);

  const current = result && result.path === path ? result : null;

  /** Replace the data locally after a mutation the server already confirmed (avoids a re-fetch). */
  const setData = useCallback(
    (update: T | ((prev: T | null) => T | null)) => {
      setResult((prev) => {
        if (!prev || prev.path !== path) return prev;
        const next = typeof update === "function" ? (update as (p: T | null) => T | null)(prev.data) : update;
        return { ...prev, data: next };
      });
    },
    [path],
  );

  return {
    data: current?.data ?? null,
    error: current?.error ?? null,
    loading: path !== null && current === null,
    reload,
    setData,
  };
}
