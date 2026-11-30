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

const nextConfig: NextConfig = {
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
