import { expect, test, type Page } from "@playwright/test";

const date = "2030-01-02";
const at = (hour: number) =>
  `${date}T${String(hour).padStart(2, "0")}:00:00+08:00`;
const user = {
  id: 42,
  username: "student",
  displayName: "学生",
  departmentCode: "CS",
  roles: [],
  roomScopes: [],
  permissions: [
    "workspace:read",
    "m1:availability:read",
    "m1:booking:create",
    "m1:booking:self:read",
    "m1:booking:self:check-in",
  ],
};

async function setup(page: Page) {
  const state = {
    risk: false,
    failRisk: false,
    posts: [] as Record<string, unknown>[],
    conflict: false,
  };
  await page.route("**/api/v1/**", async (route) => {
    const path = new URL(route.request().url()).pathname;
    let json: unknown = [];
    if (path.endsWith("/auth/me") || path.endsWith("/m1/me")) json = user;
    else if (path.endsWith("/csrf"))
      json = { token: "test", headerName: "X-M1-CSRF" };
    else if (path.endsWith("/m1/buildings"))
      json = [{ buildingCode: "JA", buildingName: "A教学楼" }];
    else if (path.endsWith("/availability/hourly"))
      json = {
        maxContinuousHours: 4,
        rooms: [
          {
            roomCode: "JA101",
            name: "自习室",
            buildingCode: "JA",
            buildingName: "A教学楼",
            slots: [12, 13, 14, 15].map((hour) => ({
              hour,
              totalSeats: 12,
              availableSeats: 9,
              available: true,
              selectable: true,
              reason: null,
            })),
          },
        ],
      };
    else if (path.endsWith("/availability/seats"))
      json = {
        roomCode: "JA101",
        roomName: "自习室",
        buildingName: "A教学楼",
        seats: [
          { seatCode: "JA101-01", outletType: "FIXED", status: "AVAILABLE" },
          { seatCode: "JA101-02", outletType: "NONE", status: "OCCUPIED" },
          {
            seatCode: "JA101-03",
            outletType: "MOVABLE_RAIL",
            status: "DISABLED",
          },
        ],
      };
    else if (path.endsWith("/m3/fault-advisories"))
      json = [
        { roomCode: "JA101", faultSummary: "窗边漏水", reportedAt: at(12) },
      ];
    else if (path.endsWith("/availability/risk-day"))
      json = state.risk
        ? {
            JA101: [
              {
                roomCode: "JA101",
                startsAt: at(14),
                endsAt: at(16),
                status: "PENDING_REVIEW",
              },
            ],
          }
        : {};
    else if (path.endsWith("/availability/risk-window")) {
      if (state.failRisk)
        return route.fulfill({
          status: 503,
          json: { message: "暂时无法确认整教室申请情况" },
        });
      json = {
        windows: state.risk
          ? [
              {
                roomCode: "JA101",
                startsAt: at(14),
                endsAt: at(15),
                status: "PENDING_REVIEW",
              },
            ]
          : [],
        confirmationToken: state.risk ? "current-token" : null,
      };
    } else if (
      path.endsWith("/m1/bookings") &&
      route.request().method() === "POST"
    ) {
      state.posts.push(route.request().postDataJSON());
      if (state.conflict) {
        state.conflict = false;
        return route.fulfill({
          status: 409,
          json: {
            code: "M2_RISK_CONFIRMATION_REQUIRED",
            message: "请确认最新风险",
          },
        });
      }
      json = { id: "00000000-0000-4000-8000-000000000001" };
    } else if (path.endsWith("/notifications/summary"))
      json = { unreadCount: 0 };
    else if (path.endsWith("/m2/access")) json = { permissions: [] };
    else if (path.endsWith("/todos/summary")) json = { todoCount: 0 };
    await route.fulfill({ status: 200, json });
  });
  await page.goto("/app/m1/search");
  await page.getByLabel("预约日期").fill(date);
  await expect(page.getByRole("button", { name: /13:00–14:00/ })).toBeEnabled();
  return state;
}

test("continuous selection, fault and newly pending risk require explicit confirmation", async ({
  page,
}) => {
  const state = await setup(page);
  await page.getByRole("button", { name: /13:00–14:00/ }).click();
  await page.getByRole("button", { name: /14:00–15:00/ }).click();
  await expect(
    page.getByRole("button", { name: /JA101-02，已占用/ }),
  ).toBeDisabled();
  await expect(
    page.getByRole("button", { name: /JA101-03，停用/ }),
  ).toBeDisabled();
  await page.getByRole("button", { name: /JA101-01，可预约/ }).click();
  state.risk = true;
  await page.getByRole("button", { name: "确认所选座位" }).click();
  const dialog = page.locator(".el-message-box");
  await expect(dialog).toContainText("窗边漏水");
  await expect(dialog).toContainText("有整教室申请正在审批");
  await dialog.getByRole("button", { name: "返回修改" }).click();
  expect(state.posts).toHaveLength(0);
  await page.getByRole("button", { name: "确认所选座位" }).click();
  state.conflict = true;
  await dialog.getByRole("button", { name: "我已了解风险，继续预约" }).click();
  await expect(page.getByRole("alert")).toContainText("请确认最新风险");
  await page.getByRole("button", { name: "确认所选座位" }).click();
  await dialog.getByRole("button", { name: "我已了解风险，继续预约" }).click();
  await expect(
    page.getByRole("status").filter({ hasText: "预约成功" }),
  ).toBeVisible();
  expect(state.posts).toHaveLength(2);
  expect(state.posts[1]).toMatchObject({
    seatCode: "JA101-01",
    startsAt: at(13),
    endsAt: at(15),
    riskConfirmationToken: "current-token",
  });
});

test("risk service failure never opens a confirmation or submits", async ({
  page,
}) => {
  const state = await setup(page);
  await page.getByRole("button", { name: /13:00–14:00/ }).click();
  await page.getByRole("button", { name: /JA101-01，可预约/ }).click();
  state.failRisk = true;
  await page.getByRole("button", { name: "确认所选座位" }).click();
  await expect(page.getByRole("alert")).toContainText(
    "暂时无法确认整教室申请情况",
  );
  await expect(page.locator(".el-message-box")).toHaveCount(0);
  expect(state.posts).toHaveLength(0);
});

test("clicking a selected hour again clears the seat and its confirmation", async ({
  page,
}) => {
  const state = await setup(page);
  const hour = page.getByRole("button", { name: /13:00–14:00/ });
  const seat = page.getByRole("button", { name: /JA101-01，可预约/ });
  const submit = page.getByRole("button", { name: "确认所选座位" });
  await hour.click();
  await seat.click();
  await expect(submit).toBeEnabled();
  await hour.click();
  await expect(hour).toHaveAttribute("aria-pressed", "false");
  await expect(submit).toHaveCount(0);
  await hour.click();
  await expect(submit).toBeDisabled();
  await page.getByRole("button", { name: /15:00–16:00/ }).click();
  await page.getByRole("button", { name: /14:00–15:00/ }).click();
  await expect(page.getByRole("heading", { name: "选择座位" })).toHaveCount(0);
  expect(state.posts).toHaveLength(0);
});
