import { test, expect } from "@playwright/test";
const password = process.env.APP_DEMO_PASSWORD;
if (!password)
  throw new Error("APP_DEMO_PASSWORD is required; run scripts/test.ps1");
test("protected route, wrong password, login, reload, logout and history", async ({
  page,
}) => {
  await page.goto("/app");
  await expect(page).toHaveURL(/\/login/);
  await page.getByLabel("账号", { exact: true }).fill("member");
  await page.getByLabel("密码", { exact: true }).fill("wrong-password");
  await page.getByRole("button", { name: /登录工作区/ }).click();
  await expect(page.getByRole("alert")).toHaveText("账号或密码不正确");
  await page.getByLabel("密码", { exact: true }).fill(password!);
  await page.getByRole("button", { name: /登录工作区/ }).click();
  await expect(page).toHaveURL(/\/app$/);
  await expect(
    page.getByRole("heading", { name: "资源功能区", exact: true }),
  ).toBeVisible();
  await expect(page.getByText("WORKSPACE", { exact: true })).toHaveCount(0);
  await page.reload();
  await expect(
    page.getByRole("heading", { name: "资源功能区", exact: true }),
  ).toBeVisible();
  await page.getByRole("button", { name: "退出登录" }).click();
  await expect(page).toHaveURL(/\/login$/);
  await page.goto("/app");
  await expect(page).toHaveURL(/\/login/);
});
test("keyboard submission, safe redirect, mobile layout and 404", async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto("/login?redirect=https://evil.example");
  await page.getByLabel("账号", { exact: true }).fill("member");
  await page.getByLabel("密码", { exact: true }).fill(password!);
  await page.getByLabel("密码", { exact: true }).press("Enter");
  await expect(page).toHaveURL(/\/app$/);
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
  await page.screenshot({
    path: "test-results/workspace-mobile.png",
    fullPage: true,
  });
  await page.getByRole("button", { name: "退出登录" }).click();
  await expect(page).toHaveURL(/\/login$/);
  await page.screenshot({
    path: "test-results/login-mobile.png",
    fullPage: true,
  });
  await page.goto("/not-a-page");
  await expect(page.getByRole("heading", { name: "页面未找到" })).toBeVisible();
});
test("expired server session returns to login", async ({ page }) => {
  await page.goto("/login");
  await page.getByLabel("账号", { exact: true }).fill("member");
  await page.getByLabel("密码", { exact: true }).fill(password!);
  await page.getByRole("button", { name: /登录工作区/ }).click();
  await expect(page).toHaveURL(/\/app$/);
  await page.context().clearCookies();
  await page.reload();
  await expect(page).toHaveURL(/\/login/);
});
test("desktop login page", async ({ page }) => {
  await page.goto("/login");
  await expect(
    page.getByRole("heading", { name: "登录你的账号" }),
  ).toBeVisible();
  await page.screenshot({
    path: "test-results/login-desktop.png",
    fullPage: true,
  });
});
