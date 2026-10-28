import { test, expect } from "@playwright/test";

const password = process.env.APP_DEMO_PASSWORD;
if (!password) {
  throw new Error("APP_DEMO_PASSWORD is required; run scripts/test.ps1");
}

function tomorrowInShanghai() {
  const today = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Shanghai",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(new Date());
  const [year, month, day] = today.split("-").map(Number);
  return new Date(Date.UTC(year, month - 1, day + 1))
    .toISOString()
    .slice(0, 10);
}

async function signIn(page: import("@playwright/test").Page, path: string) {
  await page.goto("/login");
  await page.getByLabel("账号", { exact: true }).fill("member");
  await page.getByLabel("密码", { exact: true }).fill(password!);
  await page.getByRole("button", { name: /登录工作区/ }).click();
  await expect(page).toHaveURL(/\/app$/);
  if (path !== "/app") await page.goto(path);
}

async function ensureE2eRoom(page: import("@playwright/test").Page) {
  await page.evaluate(async () => {
    const csrfResponse = await fetch("/api/v1/m1/csrf", {
      credentials: "same-origin",
    });
    if (!csrfResponse.ok) throw new Error("Could not obtain M1 CSRF token");
    const csrf = (await csrfResponse.json()) as {
      token: string;
      headerName: string;
    };

    async function request<T>(
      path: string,
      method = "GET",
      body?: unknown,
    ): Promise<T> {
      const headers = new Headers();
      if (body !== undefined) {
        headers.set("Content-Type", "application/json");
        headers.set(csrf.headerName, csrf.token);
      }
      const response = await fetch(path, {
        method,
        credentials: "same-origin",
        headers,
        ...(body === undefined ? {} : { body: JSON.stringify(body) }),
      });
      if (!response.ok) {
        if (response.status === 403) {
          throw new Error(
            "M1 E2E setup needs member to have the global M1_ADMIN role because the fixture creates a room. On a personal disposable database only, configure the one-time bootstrap for member before the first M1 request and restart the service. If another account already completed bootstrap, changing the environment variable will not transfer admin; prepare a separate disposable test environment. Never change a shared or production database for this test.",
          );
        }
        throw new Error(`M1 E2E fixture request failed (${response.status})`);
      }
      return (await response.json()) as T;
    }

    const roomInput = {
      roomCode: "E2E-LIB",
      name: "浏览器测试自习室",
      active: true,
      allowedDepartmentCode: null,
      openingWindows: Array.from({ length: 7 }, (_, index) => ({
        dayOfWeek: index + 1,
        opensAt: "07:00",
        closesAt: "22:00",
      })),
    };
    const rooms = (await request<{ roomCode: string }[]>(
      "/api/v1/m1/admin/rooms",
    )) as { roomCode: string }[];
    if (!rooms.some((room) => room.roomCode === roomInput.roomCode)) {
      await request("/api/v1/m1/admin/rooms", "POST", roomInput);
    }
    const roomSeats = await request<{ seatCode: string }[]>(
      `/api/v1/m1/admin/seats?roomCode=${roomInput.roomCode}`,
    );
    if (!roomSeats.some((seat) => seat.seatCode === "E2E-01")) {
      await request("/api/v1/m1/admin/seats", "POST", {
        seatCode: "E2E-01",
        roomCode: roomInput.roomCode,
        active: true,
        outletType: "NONE",
      });
    }
  });
}

const seatsApiPattern = /\/api\/v1\/m1\/seats\?/;

test("member searches, books, opens check-in, and cancels their own booking", async ({
  page,
}) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await signIn(page, "/app/m1/search");
  await expect(page).toHaveURL(/\/app\/m1\/search$/);
  await ensureE2eRoom(page);

  await page.goto("/app/m1/bookings");
  await expect(
    page
      .getByRole("heading", { name: "目前没有当前预约" })
      .or(page.locator(".m1-booking-card").first()),
  ).toBeVisible();
  const previousTestBooking = page
    .locator(".m1-booking-card")
    .filter({ hasText: "E2E-LIB · E2E-01" });
  if (await previousTestBooking.count()) {
    await previousTestBooking.getByRole("button", { name: "取消预约" }).click();
    await expect(previousTestBooking).toHaveCount(0);
  }

  await page.goto("/app/m1/search");
  const date = tomorrowInShanghai();
  await page.getByLabel("预约日期").fill(date);
  await page.getByLabel("开始时间").fill("09:00");
  await page.getByLabel("连续时长（小时）").fill("2");
  await page.getByRole("button", { name: "查询可用座位" }).click();
  await expect(
    page.getByRole("button", { name: "预约座位 E2E-01" }),
  ).toBeVisible();
  let submissions = 0;
  page.on("request", (request) => {
    if (
      request.method() === "POST" &&
      request.url().endsWith("/api/v1/m1/bookings")
    )
      submissions++;
  });
  await page.getByRole("button", { name: "预约座位 E2E-01" }).click();
  const confirmation = page.locator(".el-message-box");
  await expect(confirmation).toContainText("E2E-01");
  await expect(confirmation).toContainText("2 小时");
  await expect(page.locator(".m1-success")).toHaveCount(0);
  expect(submissions).toBe(0);
  await confirmation.getByRole("button", { name: "返回修改" }).click();
  expect(submissions).toBe(0);
  await page.getByRole("button", { name: "预约座位 E2E-01" }).click();
  await confirmation.getByRole("button", { name: "确认提交" }).click();
  await expect(page.locator(".m1-success")).toContainText("预约成功：E2E-01");
  expect(submissions).toBe(1);

  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);

  await page.goto("/app/m1/bookings");
  const testBooking = page
    .locator(".m1-booking-card")
    .filter({ hasText: "E2E-LIB · E2E-01" });
  await expect(testBooking).toBeVisible();
  await testBooking.getByRole("link", { name: "去签到" }).click();
  await expect(page.getByRole("heading", { name: "预约签到" })).toBeVisible();
  const dailyCode = await page.locator(".m1-daily-code strong").textContent();
  expect(dailyCode).toMatch(/^\d{6}$/);
  await page.getByLabel("输入房间每日签到码").fill(dailyCode!);
  await page.getByRole("button", { name: "确认签到" }).click();
  await expect(page.getByRole("alert")).toContainText(
    "签到仅在预约开始前 15 分钟",
  );

  await page.getByRole("link", { name: "返回我的预约" }).click();
  await testBooking.getByRole("button", { name: "取消预约" }).click();
  await expect(page.getByRole("status")).toHaveText("预约已取消。");
  await expect(testBooking).toHaveCount(0);

  await page.goto("/app/m1/admin/rooms");
  await expect(
    page.getByRole("heading", { name: "房间与座位管理" }),
  ).toBeVisible();
});

test("admin creates and edits a room and its seat in the management page", async ({
  page,
}) => {
  await signIn(page, "/app/m1/admin/rooms");
  const roomCode = "E2E-UI-LIB";
  const roomExists = await page.evaluate(async (code) => {
    const response = await fetch("/api/v1/m1/admin/rooms", {
      credentials: "same-origin",
    });
    if (!response.ok) throw new Error("Could not inspect M1 E2E rooms");
    const rooms = (await response.json()) as { roomCode: string }[];
    return rooms.some((room) => room.roomCode === code);
  }, roomCode);

  if (roomExists) {
    await page
      .locator(".m1-record-button")
      .filter({ hasText: roomCode })
      .click();
  } else {
    await page.getByRole("button", { name: "新建房间" }).click();
    await page.getByLabel("房间编码").fill(roomCode);
    await page.getByLabel("房间名称").fill("浏览器管理验收房间");
    await page.getByRole("button", { name: "保存房间" }).click();
    await expect(page.locator(".m1-success")).toHaveText("房间已创建。");
  }

  await page.getByLabel("房间名称").fill("浏览器管理验收房间（已更新）");
  await page.getByRole("button", { name: "保存房间" }).click();
  await expect(page.locator(".m1-success")).toHaveText("房间信息已保存。");
  await page.getByLabel("房间启用").uncheck();
  await page.getByRole("button", { name: "保存房间" }).click();
  await expect(page.locator(".m1-success")).toHaveText("房间信息已保存。");
  const roomButton = page
    .locator(".m1-record-button")
    .filter({ hasText: roomCode });
  await expect(roomButton).toContainText("停用");
  await roomButton.click();
  await page.getByLabel("房间启用").check();
  await page.getByRole("button", { name: "保存房间" }).click();
  await expect(page.locator(".m1-success")).toHaveText("房间信息已保存。");

  const seatCode = "E2E-UI-01";
  const seatButton = page
    .locator(".m1-seat-panel .m1-record-button")
    .filter({ hasText: seatCode });
  if (await seatButton.count()) {
    await seatButton.click();
  } else {
    await page
      .locator(".m1-seat-panel")
      .getByRole("button", { name: "添加座位" })
      .click();
    await page.getByLabel("座位编码").fill(seatCode);
    await page.getByLabel("插座类型").selectOption("FIXED");
    await page.getByRole("button", { name: "保存座位" }).click();
    await expect(page.locator(".m1-success")).toHaveText("座位已添加。");
    await page
      .locator(".m1-seat-panel .m1-record-button")
      .filter({ hasText: seatCode })
      .click();
  }

  await page.getByLabel("插座类型").selectOption("MOVABLE_RAIL");
  await page.getByRole("button", { name: "保存座位" }).click();
  await expect(page.locator(".m1-success")).toHaveText("座位信息已保存。");
  const currentSeatButton = page
    .locator(".m1-seat-panel .m1-record-button")
    .filter({ hasText: seatCode });
  await currentSeatButton.click();
  await page.getByLabel("座位启用").uncheck();
  await expect(page.getByLabel("座位启用")).not.toBeChecked();
  const updateSeatResponse = page.waitForResponse(
    (response) =>
      response.request().method() === "PATCH" &&
      response.url().includes(`/api/v1/m1/admin/seats/${seatCode}`),
  );
  await page.getByRole("button", { name: "保存座位" }).click();
  const savedSeat = await (await updateSeatResponse).json();
  expect(savedSeat.active).toBe(false);
  await expect(page.locator(".m1-success")).toHaveText("座位信息已保存。");
  await expect(currentSeatButton).toContainText("停用");
  await currentSeatButton.click();
  await page.getByLabel("座位启用").check();
  await page.getByRole("button", { name: "保存座位" }).click();
  await expect(page.locator(".m1-success")).toHaveText("座位信息已保存。");
});

test("M1 search exposes loading and service-error states", async ({ page }) => {
  await signIn(page, "/app/m1/search");
  await ensureE2eRoom(page);
  const date = tomorrowInShanghai();
  await page.getByLabel("预约日期").fill(date);
  await page.getByLabel("开始时间").fill("09:00");

  await page.route(seatsApiPattern, async (route) => {
    await new Promise((resolve) => setTimeout(resolve, 300));
    await route.continue();
  });
  const searchButton = page.getByRole("button", {
    name: /查询可用座位|正在查询/,
  });
  await searchButton.click();
  await expect(searchButton).toHaveText("正在查询…");
  await expect(
    page.getByRole("button", { name: "预约座位 E2E-01" }),
  ).toBeVisible();
  await page.unroute(seatsApiPattern);

  await page.route(seatsApiPattern, (route) =>
    route.fulfill({
      status: 503,
      contentType: "application/json",
      body: JSON.stringify({ message: "测试服务暂时不可用" }),
    }),
  );
  await searchButton.click();
  await expect(page.getByRole("alert")).toHaveText("测试服务暂时不可用");
});

test("admin route redirects a user without the required M1 permission", async ({
  page,
}) => {
  await page.route(/\/api\/v1\/m1\/me$/, (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        id: 1,
        username: "member",
        displayName: "项目成员",
        departmentCode: "CS",
        roles: [],
        permissions: ["m1:availability:read"],
        roomScopes: [],
      }),
    }),
  );
  await signIn(page, "/app/m1/admin/rooms");
  await expect(page).toHaveURL(/\/403$/);
  await expect(
    page.getByRole("heading", { name: "暂无访问权限" }),
  ).toBeVisible();
});
