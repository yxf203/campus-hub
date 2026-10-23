import { test, expect } from "@playwright/test";

const password = process.env.APP_DEMO_PASSWORD;
if (!password) {
  throw new Error("APP_DEMO_PASSWORD is required; run scripts/test.ps1");
}

const bookingId = "00000000-0000-4000-8000-000000000001";
const dailyCode = "123456";
const booking = {
  id: bookingId,
  roomCode: "E2E-CHECKIN",
  seatCode: "E2E-01",
  startsAt: "2030-10-23T09:00:00+08:00",
  endsAt: "2030-10-23T10:00:00+08:00",
  status: "RESERVED",
  createdAt: "2030-10-22T12:00:00Z",
  checkedInAt: null,
  cancellationSource: null,
};

test("member submits the room check-in code and sees the confirmed state", async ({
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
        permissions: ["m1:booking:self:read", "m1:booking:self:check-in"],
        roomScopes: [],
      }),
    }),
  );
  await page.route("**/api/v1/m1/bookings/mine**", (route) =>
    route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify([booking]),
    }),
  );
  await page.route("**/api/v1/m1/rooms/E2E-CHECKIN/daily-code", (route) =>
    route.fulfill({
      status: 403,
      contentType: "application/json",
      body: JSON.stringify({ message: "你没有管理此 M1 资源的权限" }),
    }),
  );
  let submittedCode: string | undefined;
  await page.route(
    `**/api/v1/m1/bookings/${bookingId}/check-in`,
    async (route) => {
      submittedCode = route.request().postDataJSON().dailyCode;
      await route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({
          ...booking,
          status: "CHECKED_IN",
          checkedInAt: "2030-10-23T01:00:00Z",
        }),
      });
    },
  );

  await page.goto("/login");
  await page.getByLabel("账号", { exact: true }).fill("member");
  await page.getByLabel("密码", { exact: true }).fill(password!);
  await page.getByRole("button", { name: /登录工作区/ }).click();
  await expect(page).toHaveURL(/\/app$/);
  await page.goto("/app/m1/bookings");
  await page
    .locator(".m1-booking-card")
    .getByRole("link", { name: "去签到" })
    .click();
  await expect(page.getByRole("heading", { name: "预约签到" })).toBeVisible();
  await expect(
    page.getByText(
      "当前账号没有查看房间每日签到码的权限，请向房间管理员获取签到码后输入。",
    ),
  ).toBeVisible();
  await expect(page.getByRole("alert")).toHaveCount(0);
  await page.getByLabel("输入房间每日签到码").fill(dailyCode);
  await page.getByRole("button", { name: "确认签到" }).click();

  await expect(page.getByRole("status")).toHaveText("签到成功，祝你学习顺利。");
  await expect(page.getByRole("button", { name: "已签到" })).toBeDisabled();
  await expect(
    page.getByText(
      "当前账号没有查看房间每日签到码的权限，请向房间管理员获取签到码后输入。",
    ),
  ).toHaveCount(0);
  expect(submittedCode).toBe(dailyCode);
});
