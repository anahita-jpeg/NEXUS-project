/*
 * Next.js configuration for the Nexus frontend.
 *
 * The important part for Nexus is `rewrites`: the browser only ever talks to this Next.js server
 * (same origin), and Next.js forwards /api/* to the Spring Boot backend. Benefits:
 *  - no CORS configuration is needed in development, because the browser sees a single origin;
 *  - auth cookies (Phase 4) stay first-party;
 *  - the backend can stay bound to 127.0.0.1 and is never contacted from the browser directly.
 * See docs/adr/0005-same-origin-api-proxy.md.
 */
import type { NextConfig } from "next";

const backendUrl = process.env.NEXUS_BACKEND_URL ?? "http://127.0.0.1:8080";

/*
 * Security headers on every response:
 *  - frame-ancestors 'none' / X-Frame-Options DENY: Nexus cannot be embedded in another site (clickjacking);
 *  - nosniff: the browser must not guess content types;
 *  - Referrer-Policy: URLs (which contain workspace/document ids) are not leaked to other origins;
 *  - Permissions-Policy: no camera/microphone/geolocation for this app.
 * A full script CSP is not set yet: Next.js inline bootstrap scripts need nonces, which are listed as a
 * known limitation in docs/SECURITY.md.
 */
const securityHeaders = [
  { key: "Content-Security-Policy", value: "frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'" },
  { key: "X-Frame-Options", value: "DENY" },
  { key: "X-Content-Type-Options", value: "nosniff" },
  { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
  { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=()" },
];

const nextConfig: NextConfig = {
  // Container builds (frontend/Dockerfile sets NEXT_OUTPUT_STANDALONE=1) emit a self-contained server.js with only
  // the node_modules it needs. Local `npm run dev` / `next start` keep the default output.
  ...(process.env.NEXT_OUTPUT_STANDALONE === "1" ? { output: "standalone" as const } : {}),
  experimental: {
    // Next.js buffers proxied request bodies in memory and cuts them at 10 MB by default, which silently broke
    // uploads between 10 and 20 MB (found by a manual 18 MB upload). 22 MB = the backend's multipart limit, so the
    // backend stays the authority that rejects oversized files with a proper 413.
    proxyClientMaxBodySize: "22mb",
    // Signed-in pages are guarded on the client (AppShell shows a loader until the session is restored from the
    // refresh cookie), so their content is never part of a prerendered shell. With the default level Next.js logs a
    // "dropped segment" error in development for every page under /app. Validate only segments that opt in with
    // `export const instant`; set explicitly so a future framework default cannot change it silently.
    instantInsights: {
      validationLevel: "manual-warning",
    },
  },
  async headers() {
    return [{ source: "/:path*", headers: securityHeaders }];
  },
  cacheComponents: true,
  partialPrefetching: true,
  turbopack: {
    // Pin the root to this folder: a stray package-lock.json in the user's home directory
    // otherwise makes Turbopack guess a wider root (and watch far too many files).
    root: __dirname,
    rules: {
      "*.css": {
        loaders: ["@tailwindcss/turbopack"],
        as: "*.css",
      },
    },
  },
  async rewrites() {
    return [{ source: "/api/:path*", destination: `${backendUrl}/api/:path*` }];
  },
};

export default nextConfig;
