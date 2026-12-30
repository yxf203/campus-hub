import { defineConfig, devices } from "@playwright/test";
const onActions = process.env.GITHUB_ACTIONS === "true";
export default defineConfig({
  testDir: "./src/features/m3/e2e",
  workers: 1,
  timeout: 60000,
  use: {
    baseURL: process.env.M3_E2E_BASE_URL ?? "http://127.0.0.1:15173",
    trace: onActions ? "off" : "retain-on-failure",
  },
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"] } }],
  reporter: onActions
    ? [["junit", { outputFile: `${process.env.RUNNER_TEMP}/browser.xml` }]]
    : [
        ["list"],
        ["html", { outputFolder: "playwright-report/m3", open: "never" }],
      ],
});
