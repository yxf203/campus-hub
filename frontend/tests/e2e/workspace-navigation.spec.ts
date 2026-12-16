import { expect, test } from "@playwright/test";

const password = process.env.APP_DEMO_PASSWORD;
const exampleId = "00000000-0000-4000-8000-000000000001";

const pages = [
  ["/app/m1/search", "搜索并预约座位"],
  ["/app/m1/bookings", "我的预约"],
  ["/app/m1/bookings/history", "预约历史"],
  [`/app/m1/bookings/${exampleId}/check-in`, "预约签到"],
  [`/app/m1/bookings/${exampleId}`, "预约详情"],
  // The general developer fixture does not grant classroom access.
  ...(process.env.M2_E2E_ROOM
    ? [["/app/m2/classrooms", "教室查询"] as const]
    : []),
  ["/app/m2/approval/applications", "我的申请"],
  ["/app/notifications", "我的通知"],
  ["/app/m3", "物业报修"],
  ["/403", "暂无访问权限"],
  ["/missing-workspace-page", "页面未找到"],
] as const;

const adminPages = [
  ["/app/m1/admin/rooms", "房间与座位管理"],
  ["/app/m1/admin/roles", "M1 角色与范围"],
  ["/app/m1/admin/statistics", "预约统计"],
] as const;

for (const [group, username, routes] of [
  ["member", process.env.E2E_MEMBER_USERNAME ?? "member", pages],
  ["admin", process.env.E2E_M1_ADMIN_USERNAME ?? "member", adminPages],
] as const) {
  test(`${group} pages return to campus resources below the title`, async ({
    page,
  }) => {
    if (!password) throw new Error("APP_DEMO_PASSWORD is required");
    await page.goto("/login");
    await page.getByLabel("账号", { exact: true }).fill(username);
    await page.getByLabel("密码", { exact: true }).fill(password);
    await page.getByRole("button", { name: /登录工作区/ }).click();
    await expect(page).toHaveURL(/\/app$/);
    for (const [path, title] of routes) {
      await test.step(title, async () => {
        if (title === "我的预约")
          await page.setViewportSize({ width: 390, height: 844 });
        await page.goto(path);
        const heading = page.getByRole("heading", {
          name: title,
          level: 1,
          exact: true,
        });
        const link = page.getByRole("link", {
          name: "返回校园资源功能",
          exact: true,
        });
        await expect(heading).toBeVisible();
        await expect(link).toHaveAttribute("href", "/app");
        if (title === "我的预约") {
          await expect(
            page.getByText("M1 · MY BOOKINGS", { exact: true }),
          ).toHaveCount(0);
        }
        await expect(link).toBeVisible();
        const top = await heading.boundingBox();
        const back = await link.boundingBox();
        expect(back!.y).toBeGreaterThanOrEqual(top!.y + top!.height);
        if (path.startsWith("/app/")) {
          expect(back!.x).toBeCloseTo(top!.x, 0);
        } else {
          // Standalone error pages center both the title and the link.
          expect(back!.x + back!.width / 2).toBeCloseTo(
            top!.x + top!.width / 2,
            0,
          );
        }
        await link.click();
        await expect(page).toHaveURL(/\/app$/);
        await expect(
          page.getByRole("navigation", { name: "校园资源功能" }),
        ).toBeVisible();
      });
    }
  });
}
