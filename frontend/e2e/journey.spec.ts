/*
 * The complete Nexus user journey in a real browser, against the real stack:
 * register → workspace → project → upload (PDF + Markdown + a rejected file) → background processing → semantic
 * search → grounded answer with citations → delete → session restore on reload → logout and route guard.
 * After the important UI actions, the backend API is queried directly to prove the action really changed server
 * state (not just the screen).
 */
import { expect, test } from "@playwright/test";
import { apiToken, field, makePdf, registerViaUi, shot, uniqueEmail } from "./helpers";

test.describe.configure({ mode: "serial" });

test("full journey: upload, process, search, ask with citations, delete, session handling", async ({ page, request }) => {
  const email = uniqueEmail("journey");
  await registerViaUi(page, "Journey Tester", email);
  await expect(page.getByText("No workspaces yet")).toBeVisible();
  await shot(page, "01-dashboard-empty");

  // ---- Workspace ----
  await page.getByRole("button", { name: "Create your first workspace" }).click();
  await field(page, "Name").fill("Company research");
  await page.getByRole("button", { name: "Create workspace" }).click();
  await expect(page.getByRole("heading", { level: 1, name: "Company research" })).toBeVisible();
  const workspaceId = page.url().match(/\/app\/w\/([0-9a-f-]{36})/)![1];

  // ---- Project ----
  await page.getByRole("button", { name: "Create a project" }).click();
  await field(page, "Name").fill("Annual reports");
  await page.getByRole("button", { name: "Create project" }).click();
  await page.getByRole("link", { name: /Annual reports/ }).click();
  await expect(page.getByRole("heading", { level: 1, name: "Annual reports" })).toBeVisible();
  const projectId = page.url().match(/\/p\/([0-9a-f-]{36})/)![1];

  // ---- Upload: two valid files and one that must be rejected ----
  await field(page, "Choose files to upload").setInputFiles([
    { name: "annual-report.pdf", mimeType: "application/pdf", buffer: makePdf("Revenue grew by 12 percent compared to the previous year.", "Hiring was paused in the third quarter because of budget constraints.") },
    { name: "garden.md", mimeType: "text/markdown", buffer: Buffer.from("# Tomatoes\n\nTomato plants need six to eight hours of direct sunlight every day.\n") },
    { name: "fake.pdf", mimeType: "application/pdf", buffer: Buffer.from("this is not a pdf at all") },
  ]);
  await expect(page.getByText(/fake\.pdf: File content does not match a valid PDF file/)).toBeVisible();
  const table = page.getByRole("table");
  await expect(table.getByRole("row", { name: /annual-report\.pdf/ }).getByText("Ready")).toBeVisible({ timeout: 90_000 });
  await expect(table.getByRole("row", { name: /garden\.md/ }).getByText("Ready")).toBeVisible({ timeout: 90_000 });
  await expect(table.getByRole("row", { name: /annual-report\.pdf/ })).toContainText("2 pages");
  await shot(page, "02-project-documents");

  // Backend state really changed: two COMPLETED documents with chunks, the rejected file was never stored.
  const token = await apiToken(request, email);
  const docs = await (await request.get(`/api/v1/projects/${projectId}/documents`, { headers: { Authorization: `Bearer ${token}` } })).json();
  expect(docs.totalElements).toBe(2);
  for (const d of docs.content) {
    expect(d.status).toBe("COMPLETED");
    expect(d.chunkCount).toBeGreaterThan(0);
  }

  // ---- Semantic search (no keyword overlap with the passage) ----
  await page.getByRole("link", { name: "Company research" }).click();
  await page.getByRole("link", { name: "Search" }).click();
  await field(page, "Search your documents").fill("Why did the company stop recruiting?");
  await page.getByRole("button", { name: "Search", exact: true }).click();
  const firstResult = page.getByRole("list", { name: /Results for/ }).getByRole("listitem").first();
  await expect(firstResult).toContainText("annual-report.pdf · page 2");
  await expect(firstResult).toContainText("Hiring was paused");
  await shot(page, "03-search");

  // ---- Conversation: grounded answer with a citation, then an off-topic question ----
  await page.getByRole("link", { name: "Conversations" }).click();
  await page.getByRole("button", { name: "Ask your first question" }).click();
  await page.getByRole("button", { name: "Start conversation" }).click();
  await expect(page.getByText("Ask a question about your documents")).toBeVisible();
  await field(page, "Your question").fill("How much did sales increase last year?");
  await page.getByRole("button", { name: "Ask" }).click();
  const answer = page.getByRole("article", { name: "Answer" }).first();
  await expect(answer).toContainText("12 percent", { timeout: 60_000 });
  await expect(answer.getByText("annual-report.pdf · page 1")).toBeVisible();
  await field(page, "Your question").fill("What is the boiling point of mercury?");
  await field(page, "Your question").press("Enter");
  await expect(page.getByRole("article", { name: "Answer" }).nth(1)).toContainText("Not found in your documents", { timeout: 60_000 });
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("How much did sales increase last year?");
  await shot(page, "04-chat-citations");

  // Persisted on the server: 4 messages, the grounded answer has a citation pointing at the PDF.
  const conversationId = page.url().match(/\/c\/([0-9a-f-]{36})/)![1];
  const conv = await (await request.get(`/api/v1/conversations/${conversationId}`, { headers: { Authorization: `Bearer ${token}` } })).json();
  expect(conv.messages).toHaveLength(4);
  expect(conv.messages[1].citations[0].documentName).toBe("annual-report.pdf");

  // ---- Session survives a reload (HttpOnly refresh cookie), then delete a document ----
  await page.goto(`/app/w/${workspaceId}/p/${projectId}`);
  await page.reload();
  await expect(page.getByRole("heading", { level: 1, name: "Annual reports" })).toBeVisible();
  const gardenRow = page.getByRole("table").getByRole("row", { name: /garden\.md/ });
  await gardenRow.getByRole("button", { name: "Delete" }).click();
  await gardenRow.getByRole("button", { name: "Confirm" }).click();
  await expect(page.getByRole("table").getByRole("row", { name: /garden\.md/ })).toHaveCount(0);
  const after = await (await request.get(`/api/v1/projects/${projectId}/documents`, { headers: { Authorization: `Bearer ${token}` } })).json();
  expect(after.totalElements).toBe(1);

  // ---- Processing jobs monitor shows the jobs by document name ----
  await page.goto(`/app/w/${workspaceId}?tab=jobs`);
  await expect(page.getByRole("table")).toContainText("annual-report.pdf");
  await expect(page.getByRole("table")).toContainText("Succeeded");

  // ---- Logout, then the route guard sends /app back to login with ?next= ----
  await page.getByRole("button", { name: "Log out" }).click();
  await expect(page).toHaveURL(/\/login$/);
  await page.goto("/app");
  await expect(page).toHaveURL(/\/login\?next=%2Fapp/);
});

test("validation and failure states are shown to the user", async ({ page }) => {
  await page.goto("/login");
  await field(page, "Email").fill(uniqueEmail("nobody"));
  await field(page, "Password").fill("wrong-password-123");
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByRole("main").getByRole("alert")).toContainText("Invalid email or password");
  await shot(page, "05-login-error");

  await page.goto("/register");
  await field(page, "Name").fill("Short Password");
  await field(page, "Email").fill(uniqueEmail("short"));
  // Bypass the browser's own minLength check to prove the server-side validation message is displayed.
  await field(page, "Password").evaluate((el) => el.removeAttribute("minlength"));
  await field(page, "Password").fill("short");
  await page.getByRole("button", { name: "Create account" }).click();
  await expect(page.getByText(/size must be between 10 and 72/)).toBeVisible();
});

test("another user cannot open someone else's workspace", async ({ browser }) => {
  const owner = await browser.newContext();
  const ownerPage = await owner.newPage();
  await registerViaUi(ownerPage, "Owner", uniqueEmail("owner"));
  await ownerPage.getByRole("button", { name: "New workspace" }).click();
  await field(ownerPage, "Name").fill("Private plans");
  await ownerPage.getByRole("button", { name: "Create workspace" }).click();
  await expect(ownerPage.getByRole("heading", { level: 1, name: "Private plans" })).toBeVisible();
  const privateUrl = new URL(ownerPage.url()).pathname;

  const intruder = await browser.newContext();
  const intruderPage = await intruder.newPage();
  await registerViaUi(intruderPage, "Intruder", uniqueEmail("intruder"));
  await intruderPage.goto(privateUrl);
  await expect(intruderPage.getByRole("main").getByRole("alert")).toContainText("Workspace not found");
  await expect(intruderPage.getByText("Private plans")).toHaveCount(0);
  await owner.close();
  await intruder.close();
});

test("uploads larger than 10 MB pass through the Next.js proxy (regression)", async ({ page }) => {
  // Next.js used to cut proxied bodies at 10 MB, which broke 10-20 MB uploads with a 500 (fixed via
  // proxyClientMaxBodySize). 12 MB of text is enough to cross the old limit.
  await registerViaUi(page, "Big Upload", uniqueEmail("big"));
  await page.getByRole("button", { name: "Create your first workspace" }).click();
  await field(page, "Name").fill("Big files");
  await page.getByRole("button", { name: "Create workspace" }).click();
  await page.getByRole("button", { name: "Create a project" }).click();
  await field(page, "Name").fill("Large");
  await page.getByRole("button", { name: "Create project" }).click();
  await page.getByRole("link", { name: /Large/ }).click();

  const twelveMb = Buffer.from("Twelve megabytes of plain text for the proxy regression test. ".repeat(200_000));
  await page.getByLabel("Choose files to upload").setInputFiles({ name: "large.txt", mimeType: "text/plain", buffer: twelveMb });
  await expect(page.getByText("large.txt: Uploaded, processing has started.")).toBeVisible({ timeout: 60_000 });

  // Delete straight away so the test does not leave minutes of embedding work behind.
  const row = page.getByRole("table").getByRole("row", { name: /large\.txt/ });
  await row.getByRole("button", { name: "Delete" }).click();
  await row.getByRole("button", { name: "Confirm" }).click();
  await expect(page.getByRole("table").getByRole("row", { name: /large\.txt/ })).toHaveCount(0);
});

test("pages fit a phone-sized screen without horizontal scrolling", async ({ browser }) => {
  const phone = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const page = await phone.newPage();
  await registerViaUi(page, "Phone User", uniqueEmail("phone"));
  await page.getByRole("button", { name: "Create your first workspace" }).click();
  await field(page, "Name").fill("Mobile workspace");
  await page.getByRole("button", { name: "Create workspace" }).click();
  await expect(page.getByRole("heading", { level: 1, name: "Mobile workspace" })).toBeVisible();

  // The page itself must not be wider than the screen (wide tables scroll inside their own container instead).
  const overflow = () => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  expect(await overflow()).toBeLessThanOrEqual(0);
  await page.getByRole("link", { name: "Processing jobs" }).click();
  await expect(page.getByText("No processing jobs yet")).toBeVisible();
  expect(await overflow()).toBeLessThanOrEqual(0);
  await page.goto("/app");
  await expect(page.getByRole("heading", { level: 1, name: "Workspaces" })).toBeVisible();
  expect(await overflow()).toBeLessThanOrEqual(0);
  await shot(page, "06-mobile-dashboard");
  await phone.close();
});
