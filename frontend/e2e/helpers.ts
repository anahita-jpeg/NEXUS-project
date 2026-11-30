/*
 * Helpers for the browser journeys: unique test users, real document files built in code (a valid multi-page PDF,
 * a Markdown file), a backend API client for asserting server-side state, and optional screenshots for the docs.
 */
import { expect, type APIRequestContext, type Page } from "@playwright/test";
import path from "node:path";

export const PASSWORD = "e2e-password-123";

export function uniqueEmail(prefix: string) {
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}@example.com`;
}

/** A minimal valid PDF 1.4 with one text page per argument (same construction as the backend's test helper). */
export function makePdf(...pages: string[]): Buffer {
  const objects: string[] = [
    "<< /Type /Catalog /Pages 2 0 R >>",
    `<< /Type /Pages /Kids [${pages.map((_, i) => `${4 + i * 2} 0 R`).join(" ")}] /Count ${pages.length} >>`,
    "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
  ];
  pages.forEach((text, i) => {
    objects.push(`<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> >> /Contents ${5 + i * 2} 0 R >>`);
    const stream = `BT /F1 11 Tf 50 740 Td 14 TL\n(${text.replace(/[\\()]/g, (c) => `\\${c}`)}) Tj T*\nET`;
    objects.push(`<< /Length ${Buffer.byteLength(stream, "latin1")} >>\nstream\n${stream}\nendstream`);
  });
  let out = "%PDF-1.4\n";
  const offsets: number[] = [];
  objects.forEach((body, i) => {
    offsets.push(Buffer.byteLength(out, "latin1"));
    out += `${i + 1} 0 obj\n${body}\nendobj\n`;
  });
  const xref = Buffer.byteLength(out, "latin1");
  out += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n${offsets.map((o) => `${String(o).padStart(10, "0")} 00000 n \n`).join("")}`;
  out += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
  return Buffer.from(out, "latin1");
}

/** Logs in through the API (not the UI) to read backend state as the same user. */
export async function apiToken(request: APIRequestContext, email: string): Promise<string> {
  const res = await request.post("/api/v1/auth/login", { data: { email, password: PASSWORD } });
  expect(res.ok()).toBeTruthy();
  return (await res.json()).accessToken as string;
}

export async function registerViaUi(page: Page, name: string, email: string) {
  await page.goto("/register");
  await field(page, "Name").fill(name);
  await field(page, "Email").fill(email);
  await field(page, "Password").fill(PASSWORD);
  await page.getByRole("button", { name: "Create account" }).click();
  await expect(page).toHaveURL(/\/app$/);
  await expect(page.getByRole("heading", { level: 1, name: "Workspaces" })).toBeVisible();
}

/** Screenshots for docs/screenshots, only when NEXUS_SCREENSHOTS=1. */
export async function shot(page: Page, name: string) {
  if (process.env.NEXUS_SCREENSHOTS === "1") {
    await page.screenshot({ path: path.join(__dirname, "..", "..", "docs", "screenshots", `${name}.png`), fullPage: true });
  }
}

/**
 * A form field by its label, VISIBLE ones only. Next.js 16 keeps recently visited routes mounted but hidden (React
 * <Activity>) for instant back-navigation, so e.g. the register page's "Name" field still exists in the DOM after
 * sign-up. Label queries match hidden elements too; this narrows them to what the user can actually see.
 */
export function field(page: Page, label: string) {
  return page.getByLabel(label, { exact: true }).filter({ visible: true });
}
