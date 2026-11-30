/* Open-redirect guard: only same-site paths survive. */
import { describe, expect, it } from "vitest";
import { safeNext } from "./redirect";

describe("safeNext", () => {
  it.each(["/app", "/app/w/123?tab=search"])("accepts the local path %s", (p) => {
    expect(safeNext(p)).toBe(p);
  });

  it.each([null, "", "app", "//evil.com", "https://evil.com", "/\\evil.com", "javascript:alert(1)"])(
    "rejects %s",
    (p) => {
      expect(safeNext(p)).toBe("/app");
    },
  );
});
