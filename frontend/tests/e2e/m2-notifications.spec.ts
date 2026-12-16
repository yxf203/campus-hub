import { test, expect, type BrowserContext } from "@playwright/test";
import { randomInt, randomUUID } from "node:crypto";
import { spawnSync } from "node:child_process";
const base = process.env.E2E_BASE_URL ?? "http://127.0.0.1:5273";
const room = process.env.NOTIFICATION_E2E_ROOM;
const seat = process.env.NOTIFICATION_E2E_SEAT;
function sql(query: string) {
  if (
    process.env.NOTIFICATION_TEST_DB !== "campus_notification_test" ||
    !process.env.PSQL ||
    !process.env.DB_MIGRATION_PASSWORD
  )
    throw new Error("Explicit isolated notification test database required");
  const result = spawnSync(
    process.env.PSQL,
    [
      "-XAt",
      "-h",
      "127.0.0.1",
      "-p",
      process.env.NOTIFICATION_TEST_PORT ?? "55432",
      "-U",
      process.env.DB_MIGRATION_USER!,
      "-d",
      "campus_notification_test",
      "-v",
      "ON_ERROR_STOP=1",
      "-c",
      query,
    ],
    {
      encoding: "utf8",
      env: { ...process.env, PGPASSWORD: process.env.DB_MIGRATION_PASSWORD },
    },
  );
  if (result.status !== 0) throw new Error(result.stderr);
  return result.stdout.trim();
}
async function login(context: BrowserContext, user: string, password?: string) {
  if (!room || !password)
    throw new Error(
      "Explicit notification fixtures and account passwords required",
    );
  const csrf = await (
    await context.request.get(`${base}/api/v1/auth/csrf`)
  ).json();
  expect(
    (
      await context.request.post(`${base}/api/v1/auth/login`, {
        headers: { "X-CSRF-TOKEN": csrf.token },
        form: { username: user, password },
      })
    ).status(),
  ).toBe(200);
}
async function post(
  context: BrowserContext,
  path: string,
  data: object,
  m1 = false,
) {
  const csrf = await (
    await context.request.get(`${base}/api/v1/${m1 ? "m1/csrf" : "auth/csrf"}`)
  ).json();
  return context.request.post(`${base}/api/v1${path}`, {
    headers: {
      [m1 ? "X-M1-CSRF" : "X-CSRF-TOKEN"]: csrf.token,
      ...(m1 ? { Origin: base } : { "Idempotency-Key": randomUUID() }),
    },
    data,
  });
}
// The CI room is fresh for this run. The single worker uses a different date for each submission.
let windowNumber = 0;
function testWindow() {
  const offset = process.env.CAMPUS_CI_FIXTURES
    ? windowNumber++
    : randomInt(3000);
  const date = new Date(Date.now() + (30 + offset) * 86400000)
    .toISOString()
    .slice(0, 10);
  return {
    startsAt: `${date}T10:00:00+08:00`,
    endsAt: `${date}T12:00:00+08:00`,
  };
}
async function submit(context: BrowserContext, times = testWindow()) {
  const data = {
    roomCode: room,
    ...times,
    activityName: `通知联调-${randomUUID()}`,
    purpose: "仅合成测试",
    expectedAttendees: 1,
    remarks: "独立通知测试库",
  };
  const response = await post(context, "/m2/applications", data);
  return { response, data };
}
async function task(context: BrowserContext, app: string) {
  let found: { task_id: string } | undefined;
  await expect
    .poll(async () => {
      // Older test runs may have more than one page of higher-priority tasks.
      for (let page = 1; ; page++) {
        const response = await context.request.get(
          `${base}/api/v1/m2/approval/tasks?pageSize=100&page=${page}`,
        );
        expect(response.ok()).toBeTruthy();
        const list = await response.json();
        found = list.items.find(
          (item: { application_id: string }) => item.application_id === app,
        );
        if (found || page * 100 >= list.total || !list.items.length)
          return !!found;
      }
    })
    .toBe(true);
  return found!.task_id;
}
async function own(context: BrowserContext, app: string) {
  return (
    await context.request.get(`${base}/api/v1/m2/approval/applications/${app}`)
  ).json();
}
async function notice(context: BrowserContext, type: string, object: string) {
  let found: { id: string; content: string; target_path: string } | undefined;
  await expect
    .poll(
      async () => {
        // A reminder's occurrence time may precede newer messages in this reused test database.
        for (let page = 1; ; page++) {
          const response = await context.request.get(
            `${base}/api/v1/notifications?pageSize=100&page=${page}`,
          );
          expect(response.ok()).toBeTruthy();
          const list = await response.json();
          found = list.items.find(
            (item: { type: string; object_id: string }) =>
              item.type === type && item.object_id === object,
          );
          if (found || page * 100 >= list.total || !list.items.length)
            return !!found;
        }
      },
      { timeout: 15000 },
    )
    .toBe(true);
  return found!;
}
async function readAll(context: BrowserContext) {
  for (let i = 0; i < 30; i++) {
    const data = await (
      await context.request.get(
        `${base}/api/v1/notifications?unreadOnly=true&pageSize=100`,
      )
    ).json();
    for (const item of data.items)
      expect(
        (await post(context, `/notifications/${item.id}/read`, {})).status(),
      ).toBe(204);
    if (!data.total) return;
  }
  throw new Error("Unread queue did not drain");
}
test("real M1 protects an earlier committed booking at submission", async ({
  browser,
}) => {
  const a = await browser.newContext();
  try {
    await login(a, "member", process.env.APP_DEMO_PASSWORD);
    const times = testWindow();
    const booking = await post(
      a,
      "/m1/bookings",
      { seatCode: seat, ...times },
      true,
    );
    expect(booking.status(), await booking.text()).toBe(201);
    const booked = await booking.json();
    const { response } = await submit(a, times);
    expect(response.status()).toBe(409);
    const conflict = await response.json();
    expect(conflict.code).toBe("ROOM_UNAVAILABLE");
    expect(conflict.conflicts).toContainEqual(
      expect.objectContaining({ reasonCode: "PERSONAL_BOOKING_CONFLICT" }),
    );
    expect(
      sql(`SELECT status FROM m1_booking WHERE public_id='${booked.id}'`),
    ).toBe("RESERVED");
    expect(
      sql(
        `SELECT count(*) FROM m2_application WHERE starts_at='${times.startsAt}' AND room_code='${room}'`,
      ),
    ).toBe("0");
  } finally {
    await a.close();
  }
});
test("two reviewers, notifications, real M1 receipt and later booking cancellation", async ({
  browser,
}) => {
  test.setTimeout(90000);
  const a = await browser.newContext(),
    b = await browser.newContext(),
    c = await browser.newContext();
  try {
    await login(a, "member", process.env.APP_DEMO_PASSWORD);
    await login(b, "m2_reviewer_b", process.env.APPROVAL_B_PASSWORD);
    await login(c, "m2_reviewer_c", process.env.APPROVAL_C_PASSWORD);
    const { response, data } = await submit(a);
    expect(response.status(), await response.text()).toBe(201);
    const app = (await response.json()).applicationId;
    await notice(a, "M2_APPLICATION_SUBMITTED", app);
    const first = await task(b, app);
    await notice(b, "M2_APPROVAL_TASK", first);
    expect(
      sql(
        `SELECT count(*) FROM d_notification WHERE type='M2_APPROVAL_TASK' AND object_id IN (SELECT id::text FROM m2_approval_task WHERE level=2 AND case_id=(SELECT id FROM m2_approval_case WHERE application_id='${app}'))`,
      ),
    ).toBe("0");
    // M1 must reject an unconfirmed booking, then accept the current risk token.
    const bookingTimes = {
      seatCode: seat,
      startsAt: data.startsAt,
      endsAt: data.endsAt,
    };
    const unconfirmed = await post(a, "/m1/bookings", bookingTimes, true);
    expect(unconfirmed.status(), await unconfirmed.text()).toBe(409);
    expect((await unconfirmed.json()).code).toBe(
      "M2_RISK_CONFIRMATION_REQUIRED",
    );
    const risk = await a.request.get(
      `${base}/api/v1/m1/availability/risk-window`,
      {
        params: {
          roomCode: room!,
          date: data.startsAt.slice(0, 10),
          startsAt: data.startsAt,
          durationHours: 2,
        },
      },
    );
    expect(risk.status(), await risk.text()).toBe(200);
    const snapshot = await risk.json();
    expect(snapshot.windows).toContainEqual(
      expect.objectContaining({ roomCode: room }),
    );
    expect(snapshot.confirmationToken).toBeTruthy();
    const later = await post(
      a,
      "/m1/bookings",
      { ...bookingTimes, riskConfirmationToken: snapshot.confirmationToken },
      true,
    );
    expect(later.status(), await later.text()).toBe(201);
    const booking = await later.json();
    const page = await b.newPage();
    await page.goto(`/app/m2/approval/tasks/${first}`);
    await page.getByRole("button", { name: "通过", exact: true }).click();
    await page.getByRole("button", { name: "确认提交", exact: true }).click();
    await notice(a, "M2_INITIAL_APPROVED", app);
    const second = await task(c, app);
    const assigned = await notice(c, "M2_APPROVAL_TASK", second);
    expect((await own(a, app)).application.current_level).toBe(2);
    expect(
      sql(
        `SELECT count(*) FROM d_notification WHERE type='M2_RESERVATION_CONFIRMED' AND object_id='${app}'`,
      ),
    ).toBe("0");
    expect(
      (await post(b, `/notifications/${assigned.id}/read`, {})).status(),
    ).toBe(404);
    // Preserve other scenarios' tasks. This approval must remove exactly one from the inbox.
    const otherTasks = Number(
      sql(`SELECT count(*) FROM m2_approval_task t JOIN m2_approval_case c ON c.id=t.case_id
        WHERE t.assignee_id=(SELECT assignee_id FROM m2_approval_task WHERE id='${second}')
          AND t.id<>'${second}' AND t.status='PENDING' AND t.level=c.current_level
          AND c.status='PENDING_REVIEW' AND c.deadline_at>now()`),
    );
    await readAll(c);
    const secondPage = await c.newPage();
    await secondPage.goto("/app/notifications");
    await expect(secondPage.getByTestId("notification-dot")).toBeVisible();
    const summary = secondPage
      .getByRole("status")
      .filter({ hasText: "未读通知" });
    await expect(summary).toHaveText(
      `未读通知：0 条 · 待审批：${otherTasks + 1} 项 · 报修待办：0 项`,
    );
    const card = secondPage
      .locator("article")
      .filter({ hasText: assigned.content })
      .first();
    await card.getByRole("button", { name: "查看详情", exact: false }).click();
    await expect(secondPage).toHaveURL(new RegExp(second + "$"));
    await secondPage.getByRole("button", { name: "通过", exact: true }).click();
    await secondPage
      .getByRole("button", { name: "确认提交", exact: true })
      .click();
    await expect
      .poll(async () => (await own(a, app)).application.approval_status, {
        timeout: 15000,
      })
      .toBe("APPROVED");
    await notice(a, "M2_APPROVAL_COMPLETE", app);
    await notice(a, "M2_RESERVATION_CONFIRMED", app);
    expect(
      sql(
        `SELECT state FROM m1_occupancy_block WHERE source='M2' AND source_id='${app}'`,
      ),
    ).toBe("ACTIVE");
    expect(
      sql(`SELECT status FROM m1_booking WHERE public_id='${booking.id}'`),
    ).toBe("CANCELLED_EXTERNAL");
    expect(
      sql(
        `SELECT count(*) FROM m1_outbox WHERE event_key='BOOKING_CANCELLED_EXTERNAL:${booking.id}'`,
      ),
    ).toBe("1");
    await notice(a, "M1_BOOKING_SUCCESS", booking.id);
    const cancelled = await notice(a, "M1_EXTERNAL_CANCELLATION", booking.id);
    expect(cancelled.content).toContain("整教室占用");
    expect(cancelled.target_path).toBe("/app/m1/bookings/history");
    expect(
      sql(
        `SELECT count(*) FROM d_notification WHERE type='M1_EXTERNAL_CANCELLATION' AND object_id='${booking.id}'`,
      ),
    ).toBe("1");
    await secondPage.goto("/app/notifications");
    await readAll(c);
    await secondPage.getByRole("button", { name: "刷新通知" }).click();
    await expect(summary).toHaveText(
      `未读通知：0 条 · 待审批：${otherTasks} 项 · 报修待办：0 项`,
    );
    await expect(secondPage.getByTestId("notification-dot")).toHaveCount(
      otherTasks > 0 ? 1 : 0,
    );
    const applicantPage = await a.newPage();
    if (process.env.M2_TEST_REAL_M3 === "true") {
      const csrf = await (await a.request.get(`${base}/api/v1/m3/csrf`)).json();
      const title = "投影仪无法开机";
      const report = await a.request.post(`${base}/api/v1/m3/work-orders`, {
        headers: {
          "X-M3-CSRF": csrf.token,
          Origin: base,
          "Idempotency-Key": randomUUID(),
        },
        data: {
          roomCode: room,
          title,
          description: "仅供维修人员查看的补充描述",
        },
      });
      expect(report.ok(), await report.text()).toBeTruthy();
      const alert = await notice(a, "M2_RESERVATION_FAULT", app);
      expect(alert.content).toContain(title);
      expect(alert.content).toContain("预约仍有效");
      expect(alert.target_path).toBe(`/app/m2/approval/applications/${app}`);
      await applicantPage.goto(alert.target_path);
      await expect(applicantPage.getByLabel("教室报修")).toContainText(title);
      await expect(applicantPage.getByLabel("教室报修")).not.toContainText(
        "补充描述",
      );
      await expect(
        applicantPage.getByText(`A教学楼 · ${room}`, { exact: false }),
      ).toBeVisible();
      expect((await own(a, app)).application.approval_status).toBe("APPROVED");
    }
    await applicantPage.goto("/app/notifications");
    await expect(applicantPage.getByTestId("notification-dot")).toBeVisible();
    const successCard = applicantPage
      .locator("article")
      .filter({
        has: applicantPage.getByRole("heading", { name: /整教室预约最终成功/ }),
      })
      .first();
    await expect(successCard).toContainText("M1已确认整室占用");
    await expect(successCard.locator(".el-tag--warning")).toHaveText("未读");
    await expect(successCard.locator(".el-tag--warning")).toHaveCSS(
      "opacity",
      "1",
    );
    await expect(successCard.locator(".el-tag--warning")).not.toHaveCSS(
      "background-color",
      "rgba(0, 0, 0, 0)",
    );
    await applicantPage.screenshot({
      path: ".local/notification-center.png",
      fullPage: false,
    });
    await applicantPage.setViewportSize({ width: 390, height: 844 });
    await expect(
      applicantPage.getByRole("link", { name: "通知", exact: true }),
    ).toBeVisible();
    expect(
      await applicantPage.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  } finally {
    await a.close();
    await b.close();
    await c.close();
  }
});
for (const level of [1, 2])
  test(`level ${level} rejection notifies applicant and closes chain`, async ({
    browser,
  }) => {
    const a = await browser.newContext(),
      b = await browser.newContext(),
      c = await browser.newContext();
    try {
      await login(a, "member", process.env.APP_DEMO_PASSWORD);
      await login(b, "m2_reviewer_b", process.env.APPROVAL_B_PASSWORD);
      await login(c, "m2_reviewer_c", process.env.APPROVAL_C_PASSWORD);
      const { response } = await submit(a);
      expect(response.status()).toBe(201);
      const app = (await response.json()).applicationId;
      let reviewer = b;
      if (level === 2) {
        const first = await task(b, app);
        expect(
          (
            await post(b, `/m2/approval/tasks/${first}/decision`, {
              decision: "APPROVED",
              comment: "初审同意",
              requestId: randomUUID(),
            })
          ).status(),
        ).toBe(200);
        reviewer = c;
      }
      const current = await task(reviewer, app);
      const reason = `第${level}级-用途不符-${randomUUID()}`;
      const requestId = randomUUID();
      const result = await post(
        reviewer,
        `/m2/approval/tasks/${current}/decision`,
        { decision: "REJECTED", comment: reason, requestId },
      );
      expect(result.status()).toBe(200);
      expect(
        (
          await post(reviewer, `/m2/approval/tasks/${current}/decision`, {
            decision: "REJECTED",
            comment: reason,
            requestId,
          })
        ).status(),
      ).toBe(200);
      expect((await notice(a, "M2_REJECTED", app)).content).toContain(reason);
      expect(
        sql(
          `SELECT status FROM m2_approval_case WHERE application_id='${app}'`,
        ),
      ).toBe("REJECTED");
      expect(
        sql(
          `SELECT count(*) FROM m2_approval_task WHERE case_id=(SELECT id FROM m2_approval_case WHERE application_id='${app}') AND status='PENDING'`,
        ),
      ).toBe("0");
      expect(
        sql(
          `SELECT count(*) FROM d_notification WHERE type='M2_REJECTED' AND object_id='${app}'`,
        ),
      ).toBe("1");
    } finally {
      await a.close();
      await b.close();
      await c.close();
    }
  });
test("external resource conflict never announces success", async ({
  browser,
}) => {
  const a = await browser.newContext(),
    b = await browser.newContext(),
    c = await browser.newContext();
  try {
    await login(a, "member", process.env.APP_DEMO_PASSWORD);
    await login(b, "m2_reviewer_b", process.env.APPROVAL_B_PASSWORD);
    await login(c, "m2_reviewer_c", process.env.APPROVAL_C_PASSWORD);
    const { response, data } = await submit(a);
    expect(response.status()).toBe(201);
    const app = (await response.json()).applicationId;
    const source = randomUUID();
    const block = await a.request.put(
      `${base}/api/v1/m1/internal/occupancy-blocks/M3/${source}`,
      {
        headers: { Authorization: `Bearer ${process.env.M1_M3_TOKEN}` },
        data: {
          roomCode: room,
          state: "ACTIVE",
          startsAt: data.startsAt,
          endsAt: data.endsAt,
          reason: "Synthetic maintenance conflict",
          sourceVersion: 1,
        },
      },
    );
    expect(block.status(), await block.text()).toBe(200);
    for (const context of [b, c]) {
      const id = await task(context, app);
      expect(
        (
          await post(context, `/m2/approval/tasks/${id}/decision`, {
            decision: "APPROVED",
            comment: "同意",
            requestId: randomUUID(),
          })
        ).status(),
      ).toBe(200);
    }
    await expect
      .poll(async () => (await own(a, app)).application.approval_status, {
        timeout: 15000,
      })
      .toBe("RESOURCE_CONFLICT");
    await notice(a, "M2_RESOURCE_CONFLICT", app);
    expect(
      sql(
        `SELECT count(*) FROM m1_occupancy_block WHERE source='M2' AND source_id='${app}'`,
      ),
    ).toBe("0");
    expect(
      sql(
        `SELECT count(*) FROM d_notification WHERE type='M2_RESERVATION_CONFIRMED' AND object_id='${app}'`,
      ),
    ).toBe("0");
  } finally {
    await a.close();
    await b.close();
    await c.close();
  }
});
test("reminder, timeout and withdrawal produce real notices", async ({
  browser,
}) => {
  const a = await browser.newContext(),
    b = await browser.newContext();
  try {
    await login(a, "member", process.env.APP_DEMO_PASSWORD);
    await login(b, "m2_reviewer_b", process.env.APPROVAL_B_PASSWORD);
    const { response } = await submit(a);
    expect(response.status()).toBe(201);
    const app = (await response.json()).applicationId;
    const id = await task(b, app);
    sql(
      `UPDATE m2_approval_case SET deadline_at=now()+interval '10 minutes' WHERE application_id='${app}'; UPDATE m2_approval_task SET deadline_at=now()+interval '10 minutes' WHERE id='${id}'`,
    );
    await notice(b, "M2_TASK_DUE", id);
    expect(
      (
        await post(a, `/m2/approval/applications/${app}/withdraw`, {
          requestId: randomUUID(),
        })
      ).status(),
    ).toBe(200);
    await notice(b, "M2_TASK_WITHDRAWN", id);
    const receipt = await notice(a, "M2_APPLICATION_WITHDRAWN", app);
    expect(receipt.content).toContain(room);
    expect(receipt.target_path).toBe(`/app/m2/approval/applications/${app}`);
    expect(sql(`SELECT status FROM m2_approval_task WHERE id='${id}'`)).toBe(
      "CANCELLED",
    );
    const next = await submit(a);
    expect(next.response.status()).toBe(201);
    const expired = (await next.response.json()).applicationId;
    await task(b, expired);
    sql(
      `UPDATE m2_approval_case SET deadline_at=now()-interval '1 minute' WHERE application_id='${expired}'`,
    );
    await notice(a, "M2_EXPIRED", expired);
    expect((await own(a, expired)).application.approval_status).toBe("EXPIRED");
  } finally {
    await a.close();
    await b.close();
  }
});
