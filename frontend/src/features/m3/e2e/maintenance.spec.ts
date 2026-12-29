import { expect, test } from "@playwright/test";

test("workspace access alone grants no maintenance access", async ({
  page,
}) => {
  const password = process.env.M3_E2E_PASSWORD;
  if (!password) throw new Error("Start M3BrowserFixture first");
  await page.goto("/app");
  await page.getByLabel("账号", { exact: true }).fill("rooms-only");
  await page.getByLabel("密码", { exact: true }).fill(password);
  await page.getByRole("button", { name: "登录工作区" }).click();
  await expect(page.getByRole("heading", { name: "资源功能区" })).toBeVisible();
  await expect(page.locator('a[href="/app/m3"]')).toHaveCount(0);
  for (const path of ["/app/m3", "/app/m3/orders/1"]) {
    await page.goto(path);
    await expect(page).toHaveURL(/\/403$/);
  }
  for (const path of ["me", "todos/summary", "work-orders"]) {
    expect((await page.request.get("/api/v1/m3/" + path)).status()).toBe(403);
  }
});

for (const mode of ["internal", "external"] as const) {
  test(`real M3 ${mode} report, dispatch and repair`, async ({ page }) => {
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
        page.getByRole("heading", { name: "资源功能区", exact: true }),
      ).toBeVisible();
      await page.getByRole("link", { name: /^物业报修/ }).click();
      await expect(page).toHaveURL(/\/app\/m3$/);
      await expect(
        page.getByRole("heading", { name: "物业报修", exact: true }),
      ).toBeVisible();
      if (username === "m3-student") {
        await expect(
          page.getByRole("heading", { name: "我的报修" }),
        ).toBeVisible();
      } else {
        await expect(
          page.getByRole("heading", { name: "工单列表" }),
        ).toBeVisible();
        await expect(
          page.getByRole("heading", { name: "提交报修" }),
        ).toHaveCount(0);
      }
    };
    const title = "浏览器合成灯具报修 " + Date.now();
    await login("m3-student");
    const building = page.getByLabel("教学楼", { exact: true });
    const room = page.getByLabel("房间", { exact: true });
    await expect(room).toBeDisabled();
    await building.selectOption("JA");
    await room.selectOption("JA101");
    await building.selectOption("JB");
    await expect(room).toHaveValue("");
    await room.selectOption("JB101");
    await building.selectOption("JA");
    await room.selectOption("JA101");
    await expect(page.getByLabel("紧急程度")).toHaveCount(0);
    await page.getByLabel("故障标题").fill(title);
    await page
      .getByLabel("故障描述")
      .fill("合成测试：照明无法开启，无真实个人信息。");
    await page.getByRole("button", { name: "提交报修", exact: true }).click();
    await expect(
      page.getByRole("status").filter({ hasText: "报修已提交" }),
    ).toBeVisible();
    await expect(page.locator(".details")).toContainText("已上报 · 待定级");
    await expect(page.getByRole("button", { name: "保存派单" })).toHaveCount(0);
    await page.getByRole("link", { name: "返回校园资源功能" }).click();
    await expect(
      page.getByRole("heading", { name: "资源功能区", exact: true }),
    ).toBeVisible();
    await page.goto("/app/m3");
    await page.getByRole("button", { name: "退出登录" }).click();
    await expect(page.getByLabel("账号", { exact: true })).toBeVisible();

    await login("m3-dispatcher");
    await page.getByRole("button", { name: title }).click();
    await page.getByLabel("紧急程度").selectOption("NORMAL");
    if (mode === "external") {
      await page.getByLabel("承修类型").selectOption("EXTERNAL");
      await page.getByLabel("实际外修人员或承修单位").fill("合成投影设备厂家");
      await page.getByLabel("校内经办人").selectOption("m3-manager");
    } else {
      await page.getByLabel("指派维修人员").selectOption("m3-tech");
    }
    await page.getByRole("button", { name: "保存派单" }).click();
    await expect(page.locator(".details")).toContainText("已派单");
    await page.getByRole("button", { name: "退出登录" }).click();
    await expect(page.getByLabel("账号", { exact: true })).toBeVisible();

    await login(mode === "external" ? "m3-manager" : "m3-tech");
    await page.getByRole("button", { name: title }).click();
    if (mode === "external") {
      await expect(page.locator(".details")).toContainText("合成投影设备厂家");
      await expect(page.locator(".details")).toContainText("m3-manager");
    }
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
    await expect(page.locator(".details")).toContainText("待派单人验收");
    await expect(page.locator(".timeline")).toContainText(
      "合成测试：更换灯具，确认正常。",
    );
    await page.reload();
    await page.getByRole("button", { name: title }).click();
    await expect(page.locator(".details")).toContainText("待派单人验收");
    await page.setViewportSize({ width: 390, height: 844 });
    await expect(page.getByRole("heading", { name: "工单列表" })).toBeVisible();
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
    await page.screenshot({
      path: `test-results/m3-${mode}-mobile.png`,
      fullPage: true,
    });

    // Member 6 increment: the dispatcher accepts first and rates afterwards.
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.getByRole("button", { name: "退出登录" }).click();
    await expect(page.getByLabel("账号", { exact: true })).toBeVisible();
    await login("m3-dispatcher");
    await page.getByRole("button", { name: title }).click();
    await expect(page.locator(".details")).toContainText("待派单人验收");
    await page.getByLabel("验收说明").fill("合成测试：到场试机，画面正常。");
    await page.getByRole("button", { name: "验收通过", exact: true }).click();
    await expect(
      page.getByRole("status").filter({ hasText: "验收已通过" }),
    ).toBeVisible();
    await expect(page.locator(".details")).toContainText("已完成");
    await expect(
      page.getByRole("button", { name: "提交评分", exact: true }),
    ).toBeVisible();
    await page.getByLabel("评分（1–5 分）").selectOption("4");
    await page.getByRole("button", { name: "提交评分", exact: true }).click();
    await expect(
      page.getByRole("status").filter({ hasText: "评分已保存" }),
    ).toBeVisible();
    await expect(page.locator(".details")).toContainText("4 分");
  });
}
