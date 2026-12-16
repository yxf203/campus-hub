import { test, expect, type Page } from "@playwright/test";

const room = process.env.M2_E2E_ROOM;
const closedRoom = process.env.M2_E2E_CLOSED_ROOM;
const username = process.env.E2E_MEMBER_USERNAME ?? "member";
const password = process.env.APP_DEMO_PASSWORD;
test.describe("M2 hourly classroom and application acceptance", () => {
  test.skip(
    !room,
    "Run scripts/m2-local.mjs browser against isolated campus_e2e to create explicit fixtures",
  );

  async function signIn(page: Page) {
    if (!password) throw new Error("APP_DEMO_PASSWORD required");
    await page.goto("/login");
    await page.getByLabel("账号", { exact: true }).fill(username);
    await page.getByLabel("密码", { exact: true }).fill(password);
    await page.getByRole("button", { name: /登录工作区/ }).click();
    await expect(page).toHaveURL(/\/app$/);
    await page.getByRole("link", { name: /^整教室申请/ }).click();
    await expect(page.getByRole("heading", { name: "教室查询" })).toBeVisible();
  }

  async function query(page: Page, keyword = room!) {
    await page.getByLabel("教室名称或编号", { exact: true }).fill(keyword);
    await page.getByRole("button", { name: "查询教室", exact: true }).click();
    await expect(
      page.getByRole("status").filter({ hasText: "共" }),
    ).toBeVisible();
  }

  async function useFreshTestDate(page: Page) {
    const input = page.getByLabel("使用日期", { exact: true });
    const date = new Date(`${await input.inputValue()}T00:00:00Z`);
    date.setUTCDate(date.getUTCDate() + 1 + Math.floor(Math.random() * 3000));
    await input.fill(date.toISOString().slice(0, 10));
  }

  async function chooseHour(page: Page, hour: number) {
    const start = String(hour).padStart(2, "0");
    const end = String(hour + 1).padStart(2, "0");
    await page
      .getByRole("button", { name: new RegExp(`${start}:00.*${end}:00`) })
      .click();
    await page
      .getByRole("region", { name: "已选时段" })
      .getByRole("button", { name: "申请整间教室" })
      .click();
    await expect(page.getByLabel("活动名称", { exact: true })).toBeVisible();
  }

  async function fillApplication(page: Page) {
    await page.getByLabel("活动名称", { exact: true }).fill("M2逐小时申请验收");
    await page.getByLabel("预计人数", { exact: true }).fill("12");
    await page
      .getByLabel("申请用途", { exact: true })
      .fill("验证查询、确认与真实回执。");
    await page
      .getByLabel("备注（可选）", { exact: true })
      .fill("自动化合成数据。");
    await page.getByRole("checkbox").check();
  }

  async function beginApplication(page: Page, hour: number) {
    await query(page);
    await chooseHour(page, hour);
    await fillApplication(page);
  }

  test("filters by building and renders 24 hourly states with selection boundaries", async ({
    page,
  }) => {
    await signIn(page);
    await query(page);
    const card = page.locator(".m2-hourly-room").filter({ hasText: room! });
    await expect(card).toContainText("A教学楼（JA）");
    await expect(card.locator(".m2-hour-slot")).toHaveCount(24);
    await expect(
      card.getByRole("button", { name: /09:00.*10:00/ }),
    ).toContainText("可申请");
    await expect(
      card.getByRole("button", { name: /22:00.*23:00/ }),
    ).toBeDisabled();
    await expect(
      card.getByRole("button", { name: /23:00.*24:00/ }),
    ).toBeDisabled();
    await page.getByLabel("教学楼", { exact: true }).selectOption("JB");
    await expect(page.locator(".m2-hourly-room")).toHaveCount(0);
    await page.getByLabel("教学楼", { exact: true }).selectOption("JA");
    await query(page);
    await card.getByRole("button", { name: /09:00.*10:00/ }).click();
    await card.getByRole("button", { name: /11:00.*12:00/ }).click();
    await expect(page.getByLabel("已选时段")).toContainText(
      "09:00–12:00 · 3 小时",
    );
  });

  test("shows unavailable query as unknown and allows retry", async ({
    page,
  }) => {
    await signIn(page);
    await page.getByLabel("教室名称或编号", { exact: true }).fill(room!);
    await page.route("**/api/v1/m2/classrooms/hourly**", (route) =>
      route.abort("failed"),
    );
    await page.getByRole("button", { name: "查询教室", exact: true }).click();
    await expect(page.getByRole("alert")).toContainText("时段状态未知");
    await expect(page.getByRole("button", { name: "重试查询" })).toBeVisible();
    await expect(page.locator("article")).toHaveCount(0);
    await page.unroute("**/api/v1/m2/classrooms/hourly**");
    await page.getByRole("button", { name: "重试查询" }).click();
    await expect(page.locator(".m2-hourly-room")).toHaveCount(1);
  });

  test("shows unconfigured and over-capacity hours with clear empty filtering", async ({
    page,
  }) => {
    test.skip(
      !closedRoom,
      "The isolated M2 fixture provides an unconfigured room",
    );
    await signIn(page);
    await query(page, closedRoom!);
    const closed = page
      .locator(".m2-hourly-room")
      .filter({ hasText: closedRoom! });
    await expect(closed).toContainText("尚未配置整教室申请规则");
    await expect(closed.locator(".m2-hour-slot").first()).toBeDisabled();

    await page.getByLabel("教室名称或编号", { exact: true }).fill(room!);
    await page.getByLabel("预计人数（可选）", { exact: true }).fill("31");
    await page.getByRole("button", { name: "查询教室", exact: true }).click();
    await expect(page.locator(".m2-hourly-room")).toContainText(
      "人数超过申请上限",
    );
    await page.getByRole("checkbox", { name: "仅显示可申请时段" }).check();
    await page.getByRole("button", { name: "查询教室", exact: true }).click();
    await expect(page.getByText(/没有符合筛选条件的教室/)).toBeVisible();
  });

  test("redirects anonymous direct entry to login", async ({ page }) => {
    await page.goto("/app/m2/classrooms");
    await expect(page).toHaveURL(/\/login/);
    await expect(page.getByLabel("密码", { exact: true })).toBeVisible();
    await expect(page.locator(".m2-hourly-room")).toHaveCount(0);
  });

  test("carries the selected room, date, time and attendees into the form", async ({
    page,
  }) => {
    await signIn(page);
    await page.getByLabel("预计人数（可选）", { exact: true }).fill("30");
    await query(page);
    const date = await page
      .getByLabel("使用日期", { exact: true })
      .inputValue();
    const card = page.locator(".m2-hourly-room").filter({ hasText: room! });
    await expect(card).toContainText("整室申请人数上限：30 人");
    await card.getByRole("button", { name: /16:00.*17:00/ }).click();
    await page
      .getByRole("region", { name: "已选时段" })
      .getByRole("button", { name: "申请整间教室" })
      .click();
    await expect(page).toHaveURL(/\/app\/m2\/apply\?/);
    const url = new URL(page.url());
    expect(url.searchParams.get("roomCode")).toBe(room);
    expect(url.searchParams.get("startsAt")).toBe(`${date}T16:00:00+08:00`);
    expect(url.searchParams.get("endsAt")).toBe(`${date}T17:00:00+08:00`);
    await expect(page.getByLabel("预计人数", { exact: true })).toHaveValue(
      "30",
    );
    await expect(page.getByRole("heading", { level: 2 })).toContainText(room!);
  });

  test("shows building, time, repair and pending details in confirmation; return preserves form", async ({
    page,
  }) => {
    await signIn(page);
    await page.route("**/api/v1/m2/classrooms/hourly**", async (route) => {
      const response = await route.fetch();
      const body = await response.json();
      const target = body.items.find(
        (item: { roomCode: string }) => item.roomCode === room,
      );
      if (target) {
        target.slots[9].status = "PENDING_APPLICATION";
        target.slots[9].reasonCodes = ["PENDING_APPLICATION"];
        target.slots[9].pendingApplications = [
          {
            startsAt: target.slots[9].startsAt,
            endsAt: target.slots[9].endsAt,
          },
        ];
      }
      await route.fulfill({ response, json: body });
    });
    await page.route("**/api/v1/m3/fault-advisories**", (route) =>
      route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify([
          {
            roomCode: room,
            faultSummary: "合成测试投影故障",
            reportedAt: new Date().toISOString(),
          },
        ]),
      }),
    );
    await query(page);
    await expect(
      page.getByRole("button", { name: /09:00.*待审/ }),
    ).toBeVisible();
    await chooseHour(page, 9);
    await fillApplication(page);
    await expect(page.getByText("合成测试投影故障")).toBeVisible();
    await expect(page.getByLabel("其他申请待审批")).toContainText("仍可提交");
    let posts = 0;
    page.on("request", (request) => {
      if (
        request.method() === "POST" &&
        request.url().endsWith("/api/v1/m2/applications")
      )
        posts++;
    });
    await page.getByRole("button", { name: "提交申请", exact: true }).click();
    const confirmation = page.locator(".el-message-box");
    await expect(confirmation).toContainText("A教学楼（JA）");
    await expect(confirmation).toContainText(room!);
    await expect(confirmation).toContainText("合成测试投影故障");
    await expect(confirmation).toContainText("已有其他申请待审");
    expect(posts).toBe(0);
    await confirmation.getByRole("button", { name: "返回修改" }).click();
    await expect(page.getByLabel("活动名称", { exact: true })).toHaveValue(
      "M2逐小时申请验收",
    );
    expect(posts).toBe(0);
  });

  test("rechecks and shows structured submission conflicts without creating a receipt", async ({
    page,
  }) => {
    await signIn(page);
    await query(page);
    await chooseHour(page, 9);
    await fillApplication(page);
    await page.route("**/api/v1/m2/applications", async (route) => {
      if (route.request().method() !== "POST") return route.continue();
      await route.fulfill({
        status: 409,
        contentType: "application/json",
        body: JSON.stringify({
          code: "ROOM_UNAVAILABLE",
          message: "所选时段已变化",
          requestId: "00000000-0000-4000-8000-000000000001",
          conflicts: [
            {
              startsAt: "2030-01-02T09:00:00+08:00",
              endsAt: "2030-01-02T10:00:00+08:00",
              reasonCode: "PERSONAL_BOOKING_CONFLICT",
            },
          ],
        }),
      });
    });
    await page.getByRole("button", { name: "提交申请", exact: true }).click();
    await page.getByRole("button", { name: "确认提交", exact: true }).click();
    await expect(page.getByLabel("提交冲突时段")).toContainText(
      "存在个人座位预约",
    );
    await expect(page.getByTestId("application-number")).toHaveCount(0);
  });

  test("blocks blank fields, invalid attendees and unchecked confirmation without POST", async ({
    page,
  }) => {
    await signIn(page);
    await beginApplication(page, 16);
    let posts = 0;
    page.on("request", (request) => {
      if (
        request.method() === "POST" &&
        request.url().endsWith("/api/v1/m2/applications")
      )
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

  test("recovers an actually committed application after losing the response", async ({
    page,
  }) => {
    await signIn(page);
    await useFreshTestDate(page);
    await beginApplication(page, 12);
    let applicationId = "";
    let requestKey = "";
    await page.route("**/api/v1/m2/applications", async (route) => {
      if (route.request().method() !== "POST") return route.continue();
      requestKey = route.request().headers()["idempotency-key"];
      const response = await route.fetch();
      expect(response.status()).toBe(201);
      applicationId = (await response.json()).applicationId;
      await route.abort("failed");
    });
    await page.getByRole("button", { name: "提交申请", exact: true }).click();
    await page.getByRole("button", { name: "确认提交", exact: true }).click();
    await expect(
      page.getByRole("heading", { name: "提交结果待确认" }),
    ).toBeVisible();
    await expect(page).toHaveURL(new RegExp(`requestKey=${requestKey}`));
    await page.unroute("**/api/v1/m2/applications");
    await page.getByRole("button", { name: "查询原申请结果" }).click();
    await expect(
      page.getByRole("heading", { name: "申请已提交" }),
    ).toBeVisible();
    await expect(page).toHaveURL(new RegExp(`applicationId=${applicationId}`));
  });

  test("prevents rapid duplicate submission and reloads receipt in another tab", async ({
    page,
    context,
  }) => {
    await signIn(page);
    await useFreshTestDate(page);
    await beginApplication(page, 17);
    let posts = 0;
    page.on("request", (request) => {
      if (
        request.method() === "POST" &&
        request.url().endsWith("/api/v1/m2/applications")
      )
        posts++;
    });
    const response = page.waitForResponse(
      (item) =>
        item.url().endsWith("/api/v1/m2/applications") &&
        item.request().method() === "POST",
    );
    await page
      .getByRole("button", { name: "提交申请", exact: true })
      .evaluate((button) => {
        (button as HTMLButtonElement).click();
        (button as HTMLButtonElement).click();
      });
    await page.getByRole("button", { name: "确认提交", exact: true }).click();
    expect((await response).status()).toBe(201);
    expect(posts).toBe(1);
    await expect(
      page.getByRole("heading", { name: "申请已提交" }),
    ).toBeVisible();
    const number = await page.getByTestId("application-number").textContent();
    const other = await context.newPage();
    await other.goto(page.url());
    await expect(other.getByTestId("application-number")).toHaveText(number!);
    await expect(other.getByRole("status")).toContainText(
      "待审批 · 未占用教室",
    );
    await other.close();
  });

  test("supports keyboard completion of the application form", async ({
    page,
  }) => {
    await signIn(page);
    await useFreshTestDate(page);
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

  test("renders and submits the application on a narrow screen", async ({
    page,
  }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await signIn(page);
    await useFreshTestDate(page);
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

  test("handles missing application context and invalid receipt addresses", async ({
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

  test("clears stale room results on filter changes and handles absent keywords", async ({
    page,
  }) => {
    await signIn(page);
    await query(page);
    await expect(page.locator(".m2-hourly-room")).toHaveCount(1);
    await page
      .getByLabel("教室名称或编号", { exact: true })
      .fill(`${room!}-does-not-exist`);
    await expect(page.locator(".m2-hourly-room")).toHaveCount(0);
    await page.getByRole("button", { name: "查询教室", exact: true }).click();
    await expect(page.getByText("没有符合筛选条件的教室。")).toBeVisible();
  });

  test("renders the hourly classroom grid on a narrow screen", async ({
    page,
  }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await signIn(page);
    await query(page);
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

  test("submits once and reloads the actual owned receipt", async ({
    page,
  }) => {
    await signIn(page);
    await useFreshTestDate(page);
    await query(page);
    await chooseHour(page, 20);
    await fillApplication(page);
    let posts = 0;
    page.on("request", (request) => {
      if (
        request.method() === "POST" &&
        request.url().endsWith("/api/v1/m2/applications")
      )
        posts++;
    });
    const response = page.waitForResponse(
      (r) =>
        r.url().endsWith("/api/v1/m2/applications") &&
        r.request().method() === "POST",
    );
    await page.getByRole("button", { name: "提交申请", exact: true }).click();
    const confirmation = page.locator(".el-message-box");
    await expect(confirmation).toContainText("M2逐小时申请验收");
    await confirmation.getByRole("button", { name: "确认提交" }).click();
    expect((await response).status()).toBe(201);
    expect(posts).toBe(1);
    await expect(
      page.getByRole("heading", { name: "申请已提交" }),
    ).toBeVisible();
    await expect(page.getByRole("status")).toContainText("待审批 · 未占用教室");
    const number = await page.getByTestId("application-number").textContent();
    await page.reload();
    await expect(page.getByTestId("application-number")).toHaveText(number!);
  });

  test("selected hours toggle off and keep the application window continuous", async ({
    page,
  }) => {
    await signIn(page);
    await useFreshTestDate(page);
    await page.route("**/api/v1/m2/classrooms/hourly**", async (route) => {
      const response = await route.fetch();
      const body = await response.json();
      const slot = body.items[0].slots[9];
      slot.status = "PENDING_APPLICATION";
      slot.pendingApplications = [
        { startsAt: slot.startsAt, endsAt: slot.endsAt },
      ];
      await route.fulfill({ response, json: body });
    });
    await query(page);
    const first = page.getByRole("button", { name: /09:00.*待审/ });
    const last = page.getByRole("button", { name: /11:00.*12:00/ });
    const summary = page.getByRole("region", { name: "已选时段" });
    await first.click();
    await expect(summary).toContainText("09:00–10:00");
    await first.click();
    await expect(summary).toHaveCount(0);
    await expect(first).toHaveAttribute("aria-pressed", "false");
    await first.press("Space");
    await last.click();
    await expect(summary).toContainText("09:00–12:00");
    await expect(summary).toContainText("仍可提交");
    await first.click();
    await expect(summary).toContainText("10:00–12:00");
    await expect(summary).not.toContainText("仍可提交");
    await last.click();
    await expect(summary).toContainText("10:00–11:00");
    await page.getByRole("button", { name: /10:00.*11:00/ }).click();
    await expect(
      page.getByRole("button", { name: "申请整间教室" }),
    ).toHaveCount(0);
  });
});
