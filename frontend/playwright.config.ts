import { defineConfig, devices } from "@playwright/test";
const onActions = process.env.GITHUB_ACTIONS === "true";
export default defineConfig({
  testDir: "./tests/e2e",
  // Approval scenarios require their own explicit two-reviewer fixtures.
  testIgnore: [
    ...(process.env.APPROVAL_E2E_ROOM ? [] : ["**/m2-approval.spec.ts"]),
    ...(process.env.NOTIFICATION_E2E_ROOM
      ? []
      : ["**/m2-notifications.spec.ts"]),
  ],
  fullyParallel: false,
  workers: 1,
  use: {
    baseURL: process.env.E2E_BASE_URL ?? "http://127.0.0.1:5173",
    trace: onActions ? "off" : "retain-on-failure",
  },
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"] } }],
  reporter: onActions
    ? [["junit", { outputFile: `${process.env.RUNNER_TEMP}/browser.xml` }]]
    : [["list"], ["html", { open: "never" }]],
});
