import { expect, test, type Page } from "@playwright/test";

async function mockSession(page: Page, creator = false) {
  await page.route("**/api/v1/**", async (route) => {
    const url = new URL(route.request().url());
    const user = {
      id: 42,
      username: "admin",
      displayName: "Admin",
      departmentCode: null,
      roles: ["M1_ADMIN"],
      permissions: [
        "workspace:read",
        "m1:rooms:manage",
        "m1:seats:manage",
        "m1:statistics:read",
      ],
      roomScopes: [],
    };
    if (creator) {
      user.roles = ["M1_ROOM_CREATOR"];
      user.permissions = ["workspace:read", "m1:rooms:create"];
    }
    let data: unknown = [];
    if (url.pathname.endsWith("/auth/me") || url.pathname.endsWith("/m1/me"))
      data = user;
    if (url.pathname.endsWith("/m1/csrf"))
      data = { token: "test", headerName: "X-M1-CSRF" };
    if (url.pathname.endsWith("/m1/buildings"))
      data = [
        { buildingCode: "JA", buildingName: "A教学楼" },
        { buildingCode: "JB", buildingName: "智华楼" },
      ];
    if (url.pathname.endsWith("/m1/admin/statistics/rooms"))
      data = [
        { roomCode: "JA101", buildingCode: "JA", buildingName: "A教学楼" },
        { roomCode: "JB101", buildingCode: "JB", buildingName: "智华楼" },
        { roomCode: "OLD", buildingCode: null, buildingName: null },
      ];
    if (url.pathname.endsWith("/m1/admin/statistics"))
      data = [
        {
          date: "2026-12-14",
          roomCode: "JB101",
          buildingCode: "JB",
          buildingName: "智华楼",
          openSeatHours: 12,
          reservedSeatHours: 0,
          utilization: 0,
          checkInRate: 0,
          cancellations: 0,
          noShows: 0,
        },
      ];
    await route.fulfill({ status: 200, json: data });
  });
}

test("room form requires a real number, submits the entered code, and reports duplicate errors", async ({
  page,
}) => {
  await mockSession(page);
  let submitted: Record<string, unknown> | undefined;
  await page.route("**/api/v1/m1/admin/rooms", async (route) => {
    if (route.request().method() === "POST") {
      submitted = route.request().postDataJSON();
      await route.fulfill({
        status: 409,
        json: { code: "CONFLICT", message: "房间编号已存在" },
      });
    } else await route.fulfill({ status: 200, json: [] });
  });
  await page.goto("/app/m1/admin/rooms");
  await expect(
    page.getByRole("link", { name: "返回校园资源功能" }),
  ).toHaveAttribute("href", "/app");
  const number = page.getByLabel("房号", { exact: true });
  await expect(number).toBeEmpty();
  await expect(number).toHaveAttribute("placeholder", "例如 101");
  await page
    .getByRole("combobox", { name: "教学楼", exact: true })
    .selectOption("JA");
  await number.fill("001");
  await page.getByLabel("房间名称").fill("Test");
  await page.getByLabel("座位数量").fill("1.5");
  await page.locator("form").filter({ has: number }).dispatchEvent("submit");
  await expect(page.getByRole("alert")).toContainText("整数");
  expect(submitted).toBeUndefined();
  await page.getByLabel("座位数量").fill("12");
  await page.getByRole("button", { name: "保存房间" }).click();
  await expect(page.getByRole("alert")).toContainText("房间编号已存在");
  expect(submitted).toMatchObject({
    roomCode: "JA001",
    buildingCode: "JA",
    seatCount: 12,
  });
});

test("statistics building selection limits rooms and clears the previous room", async ({
  page,
}) => {
  await mockSession(page);
  const queries: URLSearchParams[] = [];
  await page.route("**/api/v1/m1/admin/statistics?**", async (route) => {
    queries.push(new URL(route.request().url()).searchParams);
    await route.fulfill({
      status: 200,
      json: [
        {
          date: "2026-12-14",
          roomCode: "JB101",
          buildingCode: "JB",
          buildingName: "智华楼",
          openSeatHours: 12,
          reservedSeatHours: 0,
          utilization: 0,
          checkInRate: 0,
          cancellations: 0,
          noShows: 0,
        },
      ],
    });
  });
  await page.goto("/app/m1/admin/statistics");
  await expect(
    page.getByRole("link", { name: "返回校园资源功能" }),
  ).toHaveAttribute("href", "/app");
  const building = page.getByRole("combobox", { name: "教学楼", exact: true });
  const room = page.getByRole("combobox", { name: "房间（选填）" });
  await building.selectOption("JA");
  await room.selectOption("JA101");
  await building.selectOption("JB");
  await expect(room).toHaveValue("");
  await expect(room.locator('option[value="JA101"]')).toHaveCount(0);
  await room.selectOption("JB101");
  await page.getByRole("button", { name: "查询统计" }).click();
  await expect(page.getByRole("table")).toContainText("智华楼");
  await expect(page.getByRole("table")).toContainText("JB101");
  expect(queries.at(-1)?.get("buildingCode")).toBe("JB");
  expect(queries.at(-1)?.get("roomCode")).toBe("JB101");
});

test("creator only sees the new-room form and cannot open maintenance", async ({
  page,
}) => {
  await mockSession(page, true);
  const methods: string[] = [];
  await page.route("**/api/v1/m1/admin/rooms", async (route) => {
    const req = route.request();
    methods.push(req.method());
    await route.fulfill({ status: 201, json: req.postDataJSON() });
  });
  await page.goto("/app");
  const menu = page.getByRole("navigation", { name: "校园资源功能" });
  await expect(menu.getByRole("link")).toHaveCount(1);
  await menu.getByRole("link", { name: /新建房间/ }).click();
  await page
    .getByRole("combobox", { name: "教学楼", exact: true })
    .selectOption("JB");
  const number = page.getByLabel("房号", { exact: true });
  await number.fill("203");
  await page.getByLabel("房间名称").fill("智华楼 203");
  await page.getByLabel("座位数量").fill("20");
  await page.getByRole("button", { name: "保存房间" }).click();
  await expect(page.getByText("已新建 JB203，共 20 个座位。")).toBeVisible();
  await expect(number).toBeEmpty();
  await page.goto("/app/m1/admin/rooms");
  await expect(page).toHaveURL(/\/403$/);
  expect(methods).toEqual(["POST"]);
});
