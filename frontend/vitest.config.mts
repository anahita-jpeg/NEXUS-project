/*
 * Unit tests for the frontend's pure logic (API client session handling, redirect guard, formatting).
 * Node environment, no browser: page behaviour is covered by the Playwright journeys in e2e/.
 */
import path from "node:path";
import { fileURLToPath } from "node:url";
import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    environment: "node",
    include: ["src/**/*.test.ts"],
  },
  resolve: {
    alias: { "@": path.resolve(path.dirname(fileURLToPath(import.meta.url)), "src") },
  },
});
