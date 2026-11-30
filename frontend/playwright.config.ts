/*
 * Browser end-to-end tests of complete user journeys against the REAL running stack
 * (Next.js production server + Spring Boot + AI service + Qdrant + PostgreSQL). Nothing is mocked.
 *
 * Resource choices for an 8 GB laptop:
 *  - uses the Microsoft Edge already installed on Windows (channel "msedge"), so Playwright's own ~150 MB browser
 *    download is skipped (install with PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1);
 *  - one worker, headless, tests run one after another.
 *
 * Start the stack first: scripts/start-nexus.ps1 -Only qdrant,ai,backend, then `npm run build && npm start`.
 * Run: npm run test:e2e
 */
import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: "./e2e",
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 120_000,
  expect: { timeout: 15_000 },
  reporter: [["list"]],
  use: {
    baseURL: process.env.NEXUS_E2E_URL ?? "http://127.0.0.1:3000",
    channel: "msedge",
    headless: true,
    viewport: { width: 1280, height: 860 },
    trace: "retain-on-failure",
    screenshot: "only-on-failure",
  },
});
