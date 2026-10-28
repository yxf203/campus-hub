import { expect, test } from "@playwright/test";

test("real login → report → dispatch → repair → waiting for member 6 acceptance", async ({
  page,
}) => {
  const password = process.env.M3_E2E_PASSWORD;
  if (!password)
    throw new Error(
      "Start M3BrowserFixture with a synthetic M3_E2E_PASSWORD first",
    );
  const login = async (username: string) => {
    await page.goto("/app/m3");
    await page.getByLabel("账号", { exact: true }).fill(username);
    await page.getByLabel("密码", { exact: true }).fill(password);
    await page.getByRole("button", { name: "登录工作区" }).click();
    await expect(page).toHaveURL(/\/app\/?$/);
    await expect(
      page.getByRole("heading", { name: "工作区", exact: true }),
    ).toBeVisible();
    await page.getByRole("link", { name: /^物业报修/ }).click();
    await expect(page).toHaveURL(/\/app\/m3$/);
    await expect(
      page.getByRole("heading", { name: "物业报修", exact: true }),
    ).toBeVisible();
    await expect(page.locator("#m3-room")).toBeEnabled();
  };
  const title = "浏览器合成灯具报修 " + Date.now();
  await login("m3-student");
  await page.getByLabel("房间", { exact: true }).selectOption("M3-E2E-ROOM");
  await page.getByLabel("故障标题").fill(title);
  await page
    .getByLabel("故障描述")
    .fill("合成测试：照明无法开启，无真实个人信息。");
  await page.getByRole("button", { name: "提交报修", exact: true }).click();
  await expect(
    page.getByRole("status").filter({ hasText: "报修已提交" }),
  ).toBeVisible();
  await expect(page.locator(".details")).toContainText("待派单");
  await expect(page.getByRole("button", { name: "保存派单" })).toHaveCount(0);
  await page.getByRole("link", { name: "返回工作区" }).click();
  await expect(
    page.getByRole("heading", { name: "工作区", exact: true }),
  ).toBeVisible();
  await page.goto("/app/m3");
  await page.getByRole("button", { name: "退出登录" }).click();
  await expect(page.getByLabel("账号", { exact: true })).toBeVisible();

  await login("m3-dispatcher");
  await page.getByRole("button", { name: title }).click();
  await page.getByLabel("指派维修人员").selectOption("m3-tech");
  await page.getByRole("button", { name: "保存派单" }).click();
  await expect(page.locator(".details")).toContainText("已派单");
  await page.getByRole("button", { name: "退出登录" }).click();
  await expect(page.getByLabel("账号", { exact: true })).toBeVisible();

  await login("m3-tech");
  await page.getByRole("button", { name: title }).click();
  await page.getByRole("button", { name: "开始维修", exact: true }).click();
  await expect(page.getByLabel("维修记录", { exact: true })).toBeVisible({
    timeout: 20000,
  });
  await expect(page.getByRole("button", { name: "撤销报修" })).toHaveCount(0);
  await page
    .getByLabel("维修记录", { exact: true })
    .fill("合成测试：更换灯具，确认正常。");
  await page.getByRole("button", { name: "保存维修记录" }).click();
  await expect(
    page.getByRole("button", { name: "提交完工验收" }),
  ).toBeVisible();
  await page.getByRole("button", { name: "提交完工验收" }).click();
  await expect(page.locator(".details")).toContainText("待验收");
  await expect(page.locator(".timeline")).toContainText(
    "合成测试：更换灯具，确认正常。",
  );
  await page.reload();
  await page.getByRole("button", { name: title }).click();
  await expect(page.locator(".details")).toContainText("待验收");
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.locator("#m3-title")).toBeVisible();
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
  await page.screenshot({ path: "test-results/m3-mobile.png", fullPage: true });
});
