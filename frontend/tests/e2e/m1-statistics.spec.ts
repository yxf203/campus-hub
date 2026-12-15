import { test, expect } from "@playwright/test";

const password = process.env.APP_DEMO_PASSWORD;
if (!password) {
  throw new Error("APP_DEMO_PASSWORD is required; run scripts/test.ps1");
}

const authorizedM1User = {
  id: 1,
  username: "member",
  displayName: "项目成员",
  departmentCode: "CS",
  roles: [],
  permissions: ["m1:statistics:read"],
  roomScopes: [],
};

async function signIn(page: import("@playwright/test").Page) {
  await page.goto("/login");
  await page.getByLabel("账号", { exact: true }).fill("member");
  await page.getByLabel("密码", { exact: true }).fill(password!);
  await page.getByRole("button", { name: /登录工作区/ }).click();
  await expect(page).toHaveURL(/\/app$/);
}

test("statistics permission exposes the page and its filters query the API", async ({
  page,
}) => {
  const requestedQueries: string[] = [];
  await page.route("**/api/v1/m1/me", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify(authorizedM1User),
    }),
  );
  await page.route("**/api/v1/m1/buildings", (route) =>
    route.fulfill({
      status: 200,
      json: [{ buildingCode: "JB", buildingName: "智华楼" }],
    }),
  );
  await page.route("**/api/v1/m1/admin/statistics/rooms", (route) =>
    route.fulfill({
      status: 200,
      json: [{ roomCode: "JB101", buildingCode: "JB", buildingName: "智华楼" }],
    }),
  );
  await page.route("**/api/v1/m1/admin/statistics?**", async (route) => {
    requestedQueries.push(new URL(route.request().url()).search);
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify([
        {
          date: "2026-10-01",
          roomCode: "JB101",
          buildingCode: "JB",
          buildingName: "智华楼",
          openSeatHours: 42.5,
          reservedSeatHours: 16.5,
          utilization: 16.5 / 42.5,
          checkInRate: 0.8,
          cancellations: 2,
          noShows: 1,
        },
      ]),
    });
  });

  await signIn(page);
  await expect(page.getByRole("link", { name: /预约统计/ })).toBeVisible();
  await page.getByRole("link", { name: /预约统计/ }).click();
  await expect(page.getByRole("heading", { name: "预约统计" })).toBeVisible();

  await page.getByLabel("开始日期").fill("2026-10-01");
  await page.getByLabel("结束日期").fill("2026-10-02");
  await page.getByRole("combobox", { name: "教学楼" }).selectOption("JB");
  await page
    .getByRole("combobox", { name: "房间（选填）" })
    .selectOption("JB101");
  await page.getByRole("button", { name: "查询统计" }).click();

  const table = page.getByRole("table", { name: "M1 预约统计" });
  await expect(table).toContainText("JB101");
  await expect(table).toContainText("智华楼");
  await expect(table).toContainText("42.5");
  await expect(table).toContainText("16.5");
  await expect(table).toContainText("38.8%");
  await expect(table).toContainText("80.0%");
  await expect(table).toContainText("2");
  await expect(table).toContainText("1");
  expect(requestedQueries.at(-1)).toBe(
    "?from=2026-10-01&to=2026-10-02&buildingCode=JB&roomCode=JB101",
  );
});

test("statistics route rejects a user without statistics permission", async ({
  page,
}) => {
  await page.route("**/api/v1/m1/me", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        ...authorizedM1User,
        permissions: ["m1:availability:read"],
      }),
    }),
  );

  await signIn(page);
  await page.goto("/app/m1/admin/statistics");

  await expect(page).toHaveURL(/\/403$/);
  await expect(
    page.getByRole("heading", { name: "暂无访问权限" }),
  ).toBeVisible();
});
