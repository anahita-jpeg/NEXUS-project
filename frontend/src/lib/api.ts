/*
 * Minimal typed client for the Nexus backend REST API (/api/v1).
 *
 * All calls use relative URLs ("/api/..."), so they go to the Next.js server, which proxies them to
 * Spring Boot (see next.config.ts). Phase 4 will extend this with authentication handling, and
 * Phase 3 with parsing of the backend's RFC 9457 problem+json error bodies.
 */

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    message: string,
  ) {
    super(message);
    this.name = "ApiError";
  }
}

export async function apiGet<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(`/api/v1${path}`, {
    ...init,
    headers: { Accept: "application/json", ...init?.headers },
  });
  if (!response.ok) {
    throw new ApiError(response.status, `GET ${path} failed with HTTP ${response.status}`);
  }
  return (await response.json()) as T;
}

/** Mirrors SystemInfoController.SystemInfoResponse in the backend. */
export interface SystemInfo {
  name: string;
  version: string;
  serverTime: string;
}
