import { test, expect, type Page } from "@playwright/test";
const room = process.env.M2_E2E_ROOM;
const password = process.env.APP_DEMO_PASSWORD;

test.describe("M2 classroom and application acceptance", () => {
  test.skip(
    !room,
    "Run scripts/m2-local.mjs browser against isolated campus_e2e to create explicit fixtures",
  );
  async function signIn(page: Page) {
    if (!password) throw new Error("APP_DEMO_PASSWORD required");
    await page.goto("/login");
    await page.getByLabel("账号", { exact: true }).fill("member");
    await page.getByLabel("密码", { exact: true }).fill(password);
    await page.getByRole("button", { name: /登录工作区/ }).click();
    await expect(page).toHaveURL(/\/app$/);
    await page.getByRole("link", { name: /^整教室申请/ }).click();
    await expect(
      page.getByRole("heading", { name: "教室查询", exact: true }),
    ).toBeVisible();
  }
  async function search(page: Page, start = 9, keyword = room!) {
    await page
      .getByLabel("开始时间", { exact: true })
      .selectOption(String(start));
    await page
      .getByLabel("结束时间", { exact: true })
      .selectOption(String(start + 1));
    await page.getByLabel("教室名称或编号", { exact: true }).fill(keyword);
    await page.getByRole("button", { name: "查询教室", exact: true }).click();
    await expect(
      page.getByRole("status").filter({ hasText: "共" }),
    ).toBeVisible();
  }
  async function beginApplication(page: Page, start: number) {
    await search(page, start);
    const card = page
      .locator("article")
      .filter({ has: page.getByText(room!, { exact: true }) });
    await card.getByRole("button", { name: "申请整间教室" }).click();
    await expect(page.getByLabel("活动名称", { exact: true })).toBeVisible();
    await page
      .getByLabel("活动名称", { exact: true })
      .fill("课程大作业真实链路测试");
    await page.getByLabel("预计人数", { exact: true }).fill("12");
    await page
      .getByLabel("申请用途", { exact: true })
      .fill("验证查询、申请持久化和待审批回执。");
    await page
      .getByLabel("备注（可选）", { exact: true })
      .fill("合成测试记录，不代表实际预约。");
    await page.getByRole("checkbox").check();
  }
  test("queries real rooms, submits and reloads an owned persisted receipt", async ({
    page,
  }) => {
    await signIn(page);
    await beginApplication(page, 9);
    let submissions = 0;
    page.on("request", (request) => {
      if (
        request.method() === "POST" &&
        request.url().endsWith("/api/v1/m2/applications")
      )
        submissions++;
    });
    await page.getByRole("button", { name: "提交申请", exact: true }).click();
    const confirmation = page.locator(".el-message-box");
    await expect(confirmation).toContainText(room!);
    await expect(confirmation).toContainText("课程大作业真实链路测试");
    await expect(confirmation).toContainText("预计人数：12 人");
    await expect(confirmation).toContainText(
      "验证查询、申请持久化和待审批回执。",
    );
    expect(submissions).toBe(0);
    await confirmation.getByRole("button", { name: "返回修改" }).click();
    expect(submissions).toBe(0);
    await expect(page.getByLabel("活动名称", { exact: true })).toHaveValue(
      "课程大作业真实链路测试",
    );
    const response = page.waitForResponse(
      (r) =>
        r.url().endsWith("/api/v1/m2/applications") &&
        r.request().method() === "POST",
    );
    await page.getByRole("button", { name: "提交申请", exact: true }).click();
    await page.getByRole("button", { name: "确认提交", exact: true }).click();
    expect((await response).status()).toBe(201);
    expect(submissions).toBe(1);
    await expect(
      page.getByRole("heading", { name: "申请已提交" }),
    ).toBeVisible();
    await expect(page.getByRole("status")).toContainText("待审批 · 未占用教室");
    const number = await page.getByTestId("application-number").textContent();
    await page.reload();
    await expect(page.getByTestId("application-number")).toHaveText(number!);
    await page.screenshot({
      path: "test-results/m2-receipt.png",
      fullPage: true,
    });
  });
  test("explains missing policy, capacity and empty results", async ({
    page,
  }) => {
    await signIn(page);
    await search(page, 11);
    const closed = page
      .locator("article")
      .filter({ has: page.getByText(room! + "-closed", { exact: true }) });
    await expect(closed).toContainText("尚未配置整教室申请规则");
    await expect(
      closed.getByRole("button", { name: "申请整间教室" }),
    ).toBeDisabled();
    await page.getByLabel("预计人数（可选）", { exact: true }).fill("31");
    await page.getByRole("button", { name: "查询教室", exact: true }).click();
    await expect(
      page.getByText("人数超过申请上限", { exact: true }),
    ).toBeVisible();
    await page.getByRole("checkbox", { name: "仅显示可申请教室" }).check();
    await page.getByRole("button", { name: "查询教室", exact: true }).click();
    await expect(page.getByText(/没有符合条件的教室/)).toBeVisible();
  });
  test("rejects invalid date range locally without a query", async ({
    page,
  }) => {
    await signIn(page);
    await page.getByLabel("结束时间", { exact: true }).selectOption("15");
    await page.getByRole("button", { name: "查询教室", exact: true }).click();
    await expect(page.getByRole("alert")).toContainText("1–4 小时");
  });
  test("recovers actual committed application after deliberately lost response", async ({
    page,
  }) => {
    await signIn(page);
    await beginApplication(page, 12);
    let id = "";
    let key = "";
    await page.route("**/api/v1/m2/applications", async (route) => {
      if (route.request().method() !== "POST") return route.continue();
      key = route.request().headers()["idempotency-key"];
      const actual = await route.fetch();
      expect(actual.status()).toBe(201);
      id = (await actual.json()).applicationId;
      await route.abort("failed");
    });
    await page.getByRole("button", { name: "提交申请", exact: true }).click();
    await page.getByRole("button", { name: "确认提交", exact: true }).click();
    await expect(
      page.getByRole("heading", { name: "提交结果待确认" }),
    ).toBeVisible();
    await expect(page).toHaveURL(new RegExp("requestKey=" + key));
    await page.unroute("**/api/v1/m2/applications");
    await page.getByRole("button", { name: "查询原申请结果" }).click();
    await expect(
      page.getByRole("heading", { name: "申请已提交" }),
    ).toBeVisible();
    await expect(page).toHaveURL(new RegExp("applicationId=" + id));
  });
  test("shows retryable read failure without showing false availability", async ({
    page,
  }) => {
    await signIn(page);
    await page.route("**/api/v1/m2/classrooms?**", (route) =>
      route.abort("failed"),
    );
    await page.getByRole("button", { name: "查询教室", exact: true }).click();
    await expect(page.getByRole("alert")).toBeVisible();
    await expect(page.locator("article")).toHaveCount(0);
    await page.unroute("**/api/v1/m2/classrooms?**");
    await search(page, 14);
    await expect(page.locator("article")).toHaveCount(2);
  });
  test("redirects anonymous direct entry to login", async ({ page }) => {
    await page.goto("/app/m2/classrooms");
    await expect(page).toHaveURL(/\/login/);
    await expect(page.getByLabel("密码", { exact: true })).toBeVisible();
    await expect(page.locator("article")).toHaveCount(0);
  });
  test("carries selected room time and maximum attendees into application", async ({
    page,
  }) => {
    await signIn(page);
    await page.getByLabel("预计人数（可选）", { exact: true }).fill("30");
    await search(page, 16);
    const date = await page
      .getByLabel("使用日期", { exact: true })
      .inputValue();
    const card = page
      .locator("article")
      .filter({ has: page.getByText(room!, { exact: true }) });
    await expect(card).toContainText("当前可申请");
    await page.screenshot({
      path: "test-results/m2-query-desktop.png",
      fullPage: true,
    });
    await card.getByRole("button", { name: "申请整间教室" }).click();
    await expect(page).toHaveURL(/\/app\/m2\/apply\?/);
    const url = new URL(page.url());
    expect(url.searchParams.get("roomCode")).toBe(room);
    expect(url.searchParams.get("startsAt")).toBe(date + "T16:00:00+08:00");
    expect(url.searchParams.get("endsAt")).toBe(date + "T17:00:00+08:00");
    await expect(page.getByLabel("预计人数", { exact: true })).toHaveValue(
      "30",
    );
    await expect(page.getByRole("heading", { level: 2 })).toContainText(room!);
  });
  test("blocks blank whitespace invalid counts and unchecked confirmation without POST", async ({
    page,
  }) => {
    await signIn(page);
    await beginApplication(page, 16);
    let posts = 0;
    page.on("request", (r) => {
      if (r.method() === "POST" && r.url().endsWith("/api/v1/m2/applications"))
        posts++;
    });
    const submit = page.getByRole("button", { name: "提交申请", exact: true });
    for (const label of ["活动名称", "申请用途"]) {
      const input = page.getByLabel(label, { exact: true });
      const previous = await input.inputValue();
      await input.fill("");
      await submit.click();
      expect(
        await input.evaluate(
          (el) => (el as HTMLInputElement).validity.valueMissing,
        ),
      ).toBe(true);
      await input.fill("   ");
      await submit.click();
      await expect(page.getByRole("alert")).toContainText("请完整填写");
      await input.fill(previous);
    }
    const count = page.getByLabel("预计人数", { exact: true });
    for (const value of ["0", "-1", "1.5", "31"]) {
      await count.fill(value);
      await submit.click();
      expect(
        await count.evaluate((el) => (el as HTMLInputElement).checkValidity()),
      ).toBe(false);
    }
    await count.fill("12");
    await page.getByRole("checkbox").uncheck();
    await expect(submit).toBeDisabled();
    expect(posts).toBe(0);
  });
  test("guards rapid repeated submit and reopens saved receipt in another tab", async ({
    page,
    context,
  }) => {
    await signIn(page);
    await beginApplication(page, 17);
    let posts = 0;
    page.on("request", (r) => {
      if (r.method() === "POST" && r.url().endsWith("/api/v1/m2/applications"))
        posts++;
    });
    const response = page.waitForResponse(
      (r) =>
        r.url().endsWith("/api/v1/m2/applications") &&
        r.request().method() === "POST",
    );
    await page
      .getByRole("button", { name: "提交申请", exact: true })
      .evaluate((el) => {
        (el as HTMLButtonElement).click();
        (el as HTMLButtonElement).click();
      });
    await page.getByRole("button", { name: "确认提交", exact: true }).click();
    expect((await response).status()).toBe(201);
    await expect(
      page.getByRole("heading", { name: "申请已提交" }),
    ).toBeVisible();
    expect(posts).toBe(1);
    const number = await page.getByTestId("application-number").textContent();
    const other = await context.newPage();
    await other.goto(page.url());
    await expect(other.getByTestId("application-number")).toHaveText(number!);
    await expect(other.getByRole("status")).toContainText(
      "待审批 · 未占用教室",
    );
    await other.close();
  });
  test("fills and submits application with keyboard navigation", async ({
    page,
  }) => {
    await signIn(page);
    await beginApplication(page, 18);
    await page.getByRole("checkbox").uncheck();
    await page.getByLabel("活动名称", { exact: true }).focus();
    await page.keyboard.press("ControlOrMeta+A");
    await page.keyboard.type("Keyboard acceptance");
    await page.keyboard.press("Tab");
    await expect(page.getByLabel("预计人数", { exact: true })).toBeFocused();
    await page.keyboard.press("Tab");
    await expect(page.getByLabel("申请用途", { exact: true })).toBeFocused();
    await page.keyboard.press("ControlOrMeta+A");
    await page.keyboard.type("Synthetic keyboard acceptance only");
    await page.keyboard.press("Tab");
    await expect(
      page.getByLabel("备注（可选）", { exact: true }),
    ).toBeFocused();
    await page.keyboard.press("Tab");
    await expect(page.getByRole("checkbox")).toBeFocused();
    await page.keyboard.press("Space");
    await page.keyboard.press("Tab");
    await expect(
      page.getByRole("button", { name: "提交申请", exact: true }),
    ).toBeFocused();
    await page.keyboard.press("Enter");
    await page.getByRole("button", { name: "确认提交", exact: true }).click();
    await expect(
      page.getByRole("heading", { name: "申请已提交" }),
    ).toBeVisible();
    await expect(
      page.getByText("Keyboard acceptance", { exact: true }),
    ).toBeVisible();
  });
  test("renders and submits mobile application without overflow", async ({
    page,
  }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await signIn(page);
    await beginApplication(page, 19);
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
    await page.screenshot({
      path: "test-results/m2-application-mobile.png",
      fullPage: true,
    });
    await page.getByRole("button", { name: "提交申请", exact: true }).click();
    await page.getByRole("button", { name: "确认提交", exact: true }).click();
    await expect(
      page.getByRole("heading", { name: "申请已提交" }),
    ).toBeVisible();
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
    await page.screenshot({
      path: "test-results/m2-receipt-mobile.png",
      fullPage: true,
    });
  });
  test("handles missing context and invalid receipt addresses safely", async ({
    page,
  }) => {
    await signIn(page);
    await page.goto("/app/m2/apply");
    await expect(page.getByRole("alert")).toContainText("请从教室查询页");
    await expect(
      page.getByRole("button", { name: "提交申请", exact: true }),
    ).toHaveCount(0);
    await page.goto("/app/m2/apply?applicationId=not-a-uuid");
    await expect(page.getByRole("alert")).toContainText("无法读取申请信息");
    await expect(page.getByTestId("application-number")).toHaveCount(0);
    await page.goto(
      "/app/m2/apply?applicationId=00000000-0000-4000-8000-000000000000",
    );
    await expect(page.getByRole("alert")).toBeVisible();
    await expect(page.getByTestId("application-number")).toHaveCount(0);
  });
  test("clears stale search cards on filter change and handles absent keywords", async ({
    page,
  }) => {
    await signIn(page);
    await search(page, 20);
    await expect(page.locator("article")).toHaveCount(2);
    await page
      .getByLabel("教室名称或编号", { exact: true })
      .fill(room! + "-does-not-exist");
    await expect(page.locator("article")).toHaveCount(0);
    await page.getByRole("button", { name: "查询教室", exact: true }).click();
    await expect(page.getByText(/没有符合条件的教室/)).toBeVisible();
  });
  test("renders mobile query without horizontal overflow", async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await signIn(page);
    await search(page, 15);
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
    await page.screenshot({
      path: "test-results/m2-query-mobile.png",
      fullPage: true,
    });
  });
});
