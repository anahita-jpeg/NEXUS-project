/*
 * The API client's session logic, with fetch replaced by a scripted fake:
 *  - a 401 triggers ONE refresh and a retry with the new token;
 *  - five parallel 401s share a single refresh call (two refreshes would replay the same refresh token, which the
 *    backend treats as theft);
 *  - a failed refresh reports the session as lost;
 *  - problem+json errors become ApiError with field errors.
 */
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api, ApiError, setAccessToken, setSessionLostHandler } from "./api";

type Call = { url: string; auth: string | null };

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

let calls: Call[];

beforeEach(() => {
  calls = [];
  setAccessToken("expired-token");
  setSessionLostHandler(null);
});

afterEach(() => vi.unstubAllGlobals());

/** Fake backend: protected routes accept only "fresh-token"; refresh succeeds unless told otherwise. */
function fakeBackend({ refreshOk = true, refreshDelayMs = 0 } = {}) {
  vi.stubGlobal("fetch", async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    const headers = new Headers(init?.headers);
    calls.push({ url, auth: headers.get("Authorization") });
    if (url.endsWith("/auth/refresh")) {
      await new Promise((r) => setTimeout(r, refreshDelayMs));
      return refreshOk
        ? json(200, { accessToken: "fresh-token", tokenType: "Bearer", expiresAt: "", user: { id: "u", email: "e", displayName: "d", createdAt: "" } })
        : json(401, { detail: "Invalid refresh token" });
    }
    return headers.get("Authorization") === "Bearer fresh-token" ? json(200, { ok: true }) : json(401, { detail: "expired" });
  });
}

describe("api session handling", () => {
  it("refreshes once on 401 and retries with the new token", async () => {
    fakeBackend();
    await expect(api("/workspaces")).resolves.toEqual({ ok: true });
    expect(calls.map((c) => c.url)).toEqual(["/api/v1/workspaces", "/api/v1/auth/refresh", "/api/v1/workspaces"]);
    expect(calls[2].auth).toBe("Bearer fresh-token");
  });

  it("shares ONE refresh between parallel requests", async () => {
    fakeBackend({ refreshDelayMs: 20 });
    const results = await Promise.all([1, 2, 3, 4, 5].map((i) => api(`/r${i}`)));
    expect(results).toHaveLength(5);
    expect(calls.filter((c) => c.url.endsWith("/auth/refresh"))).toHaveLength(1);
  });

  it("reports a lost session when the refresh fails", async () => {
    fakeBackend({ refreshOk: false });
    const lost = vi.fn();
    setSessionLostHandler(lost);
    await expect(api("/workspaces")).rejects.toBeInstanceOf(ApiError);
    expect(lost).toHaveBeenCalledOnce();
  });

  it("turns problem+json into ApiError with field errors", async () => {
    vi.stubGlobal("fetch", async () =>
      json(400, { title: "Bad Request", detail: "Validation failed", errors: [{ field: "name", message: "must not be blank" }] }),
    );
    const err = (await api("/workspaces", { method: "POST", body: { name: "" } }).catch((e: unknown) => e)) as ApiError;
    expect(err).toBeInstanceOf(ApiError);
    expect(err.status).toBe(400);
    expect(err.fieldErrors).toEqual({ name: "must not be blank" });
  });
});
