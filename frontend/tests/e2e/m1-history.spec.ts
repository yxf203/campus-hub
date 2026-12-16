import { test, expect } from "@playwright/test";

const password = process.env.APP_DEMO_PASSWORD;
if (!password) {
  throw new Error("APP_DEMO_PASSWORD is required; run scripts/test.ps1");
}

test("member can view a past booking and start a new search for its seat", async ({
  page,
}) => {
  await page.route("**/api/v1/m1/me", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        id: 1,
        username: "member",
        displayName: "项目成员",
        departmentCode: "CS",
        roles: [],
        permissions: [
          "m1:booking:self:read",
          "m1:availability:read",
          "m1:booking:create",
        ],
        roomScopes: [],
      }),
    }),
  );
  await page.route("**/api/v1/m1/bookings/mine**", (route) => {
    const history = new URL(route.request().url()).searchParams.get("history");
    return route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify(
        history === "true"
          ? [
              {
                id: "00000000-0000-4000-8000-000000000002",
                roomCode: "LIB-A",
                seatCode: "A-01",
                startsAt: "2026-10-20T09:00:00+08:00",
                endsAt: "2026-10-20T10:00:00+08:00",
                status: "CANCELLED",
                createdAt: "2026-10-19T12:00:00Z",
                checkedInAt: null,
                cancellationSource: "USER",
              },
            ]
          : [],
      ),
    });
  });
  await page.route("**/api/v1/m1/availability/hourly?**", (route) => {
    const building = new URL(route.request().url()).searchParams.get(
      "buildingCode",
    );
    return route.fulfill({
      status: 200,
      json: {
        maxContinuousHours: 4,
        rooms:
          building === "UNASSIGNED"
            ? [
                {
                  roomCode: "LIB-A",
                  name: "历史房间",
                  buildingCode: null,
                  buildingName: null,
                  slots: [],
                },
              ]
            : [],
      },
    });
  });

  await page.goto("/login");
  await page.getByLabel("账号", { exact: true }).fill("member");
  await page.getByLabel("密码", { exact: true }).fill(password!);
  await page.getByRole("button", { name: /登录工作区/ }).click();
  await expect(page).toHaveURL(/\/app$/);
  await page.goto("/app/m1/bookings");
  await page.getByRole("link", { name: "查看预约历史" }).click();

  await expect(page.getByRole("heading", { name: "预约历史" })).toBeVisible();
  await expect(page.locator(".m1-booking-card")).toContainText("LIB-A · A-01");
  await page.getByRole("button", { name: "再约一次" }).click();

  await expect(page).toHaveURL(/\/app\/m1\/search\?.*roomCode=LIB-A/);
  await expect(page.getByLabel("教学楼")).toHaveValue("UNASSIGNED");
  await expect(
    page.locator(".room-row").filter({ hasText: "LIB-A" }),
  ).toBeVisible();
});
