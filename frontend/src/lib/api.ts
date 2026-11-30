/*
 * The one HTTP client for the Nexus backend (/api/v1, reached through the same-origin Next.js proxy).
 *
 * Session model (see docs/SECURITY.md):
 *  - The ACCESS token (15-minute JWT) is kept only in memory (a module variable), never in localStorage, so an
 *    XSS bug cannot read it from storage, and it disappears when the tab closes.
 *  - The REFRESH token is an HttpOnly cookie set by the backend; JavaScript never sees it. The browser sends it
 *    automatically to /api/v1/auth/refresh.
 *  - On a 401, the client refreshes ONCE and retries. Refreshes are single-flight: if five requests fail at the
 *    same time, they share one refresh call. Two parallel refreshes would present the same refresh token twice,
 *    and the backend's reuse detection would (correctly) revoke the whole session.
 *
 * Errors: every non-2xx response becomes an ApiError carrying the RFC 9457 problem fields, so the UI can show the
 * backend's `detail` and per-field validation errors.
 */
import type { TokenResponse } from "./types";

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    message: string,
    public readonly fieldErrors: Record<string, string> = {},
    public readonly problem: Record<string, unknown> = {},
  ) {
    super(message);
    this.name = "ApiError";
  }
}

let accessToken: string | null = null;
let refreshInFlight: Promise<TokenResponse | null> | null = null;
let onSessionLost: (() => void) | null = null;

export function setAccessToken(token: string | null) {
  accessToken = token;
}

/** The AuthProvider registers this so a failed refresh logs the user out of the UI. */
export function setSessionLostHandler(handler: (() => void) | null) {
  onSessionLost = handler;
}

/** Exchanges the refresh cookie for a new access token. Resolves to null when there is no valid session. */
export function refreshSession(): Promise<TokenResponse | null> {
  if (!refreshInFlight) {
    refreshInFlight = fetch("/api/v1/auth/refresh", { method: "POST", credentials: "same-origin" })
      .then(async (res) => {
        if (!res.ok) {
          accessToken = null;
          return null;
        }
        const body = (await res.json()) as TokenResponse;
        accessToken = body.accessToken;
        return body;
      })
      .catch(() => null)
      .finally(() => {
        refreshInFlight = null;
      });
  }
  return refreshInFlight;
}

type Body = Record<string, unknown> | FormData | undefined;

interface RequestOptions {
  method?: string;
  body?: Body;
  signal?: AbortSignal;
  /** Return the raw Response (for downloads) instead of parsed JSON. */
  raw?: boolean;
}

async function send(path: string, opts: RequestOptions): Promise<Response> {
  const headers: Record<string, string> = { Accept: "application/json" };
  if (accessToken) headers.Authorization = `Bearer ${accessToken}`;
  let body: BodyInit | undefined;
  if (opts.body instanceof FormData) {
    body = opts.body; // the browser sets the multipart boundary itself
  } else if (opts.body !== undefined) {
    headers["Content-Type"] = "application/json";
    body = JSON.stringify(opts.body);
  }
  return fetch(`/api/v1${path}`, { method: opts.method ?? "GET", headers, body, signal: opts.signal, credentials: "same-origin" });
}

export async function api<T>(path: string, opts: RequestOptions = {}): Promise<T> {
  let res = await send(path, opts);
  if (res.status === 401 && !path.startsWith("/auth/")) {
    const refreshed = await refreshSession();
    if (refreshed) {
      res = await send(path, opts);
    } else {
      onSessionLost?.();
    }
  }
  if (!res.ok) {
    throw await toApiError(res);
  }
  if (opts.raw) {
    return res as unknown as T;
  }
  if (res.status === 204) {
    return undefined as T;
  }
  return (await res.json()) as T;
}

async function toApiError(res: Response): Promise<ApiError> {
  let problem: Record<string, unknown> = {};
  try {
    problem = await res.json();
  } catch {
    // non-JSON error body (e.g. proxy error page)
  }
  const fieldErrors: Record<string, string> = {};
  if (Array.isArray(problem.errors)) {
    for (const e of problem.errors as { field?: string; message?: string }[]) {
      if (e.field && e.message && !fieldErrors[e.field]) fieldErrors[e.field] = e.message;
    }
  }
  const detail = typeof problem.detail === "string" ? problem.detail : defaultMessage(res.status);
  return new ApiError(res.status, detail, fieldErrors, problem);
}

function defaultMessage(status: number) {
  if (status === 502 || status === 503 || status === 504) return "The server is temporarily unavailable. Please try again.";
  if (status >= 500) return "Something went wrong on the server.";
  return `Request failed (HTTP ${status})`;
}

/** A user-facing message for any error thrown by api(). */
export function errorMessage(err: unknown): string {
  if (err instanceof ApiError) return err.message;
  if (err instanceof TypeError) return "Cannot reach the server. Check that Nexus is running.";
  return "Unexpected error.";
}

/** Downloads a protected file: fetch with the bearer token, then hand the blob to the browser. */
export async function downloadFile(path: string, filename: string) {
  const res = await api<Response>(path, { raw: true });
  const url = URL.createObjectURL(await res.blob());
  const a = document.createElement("a");
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  URL.revokeObjectURL(url);
}
