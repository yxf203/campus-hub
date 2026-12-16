import { test, expect, type BrowserContext, type Page } from "@playwright/test";
import { randomUUID, randomInt } from "node:crypto";
const base = process.env.E2E_BASE_URL ?? "http://127.0.0.1:5173";
const room = process.env.APPROVAL_E2E_ROOM;
async function chooseStatus(page: Page, name: string) {
  await page
    .locator(".el-select")
    .filter({
      has: page.getByRole("combobox", { name: "申请状态" }),
    })
    .click();
  await page.getByRole("option", { name, exact: true }).click();
  await page.getByRole("button", { name: "搜索", exact: true }).click();
}
async function login(
  context: BrowserContext,
  username: string,
  password?: string,
) {
  if (!password || !room)
    throw new Error(
      "Explicit isolated APPROVAL_E2E_ROOM and account passwords are required",
    );
  const token = await (
    await context.request.get(`${base}/api/v1/auth/csrf`)
  ).json();
  const response = await context.request.post(`${base}/api/v1/auth/login`, {
    form: { username, password },
    headers: { "X-CSRF-TOKEN": token.token },
  });
  expect(response.status()).toBe(200);
}
// Only the fresh single-worker CI fixture can safely reuse the same date range across runs.
let applicationNumber = 0;
async function createApplication(context: BrowserContext) {
  for (let attempt = 0; attempt < 5; attempt++) {
    const offset = process.env.CAMPUS_CI_FIXTURES
      ? applicationNumber++
      : randomInt(1500);
    const date = new Date(Date.now() + (30 + offset) * 86400000)
      .toISOString()
      .slice(0, 10);
    const token = await (
      await context.request.get(`${base}/api/v1/auth/csrf`)
    ).json();
    const response = await context.request.post(
      `${base}/api/v1/m2/applications`,
      {
        headers: {
          "X-CSRF-TOKEN": token.token,
          "Idempotency-Key": randomUUID(),
        },
        data: {
          roomCode: room,
          startsAt: `${date}T10:00:00+08:00`,
          endsAt: `${date}T12:00:00+08:00`,
          activityName: `审批浏览器测试-${randomUUID()}`,
          purpose: "合成浏览器测试",
          expectedAttendees: 10,
          remarks: "仅隔离演示库",
        },
      },
    );
    if (
      response.status() === 409 &&
      (await response.json()).code === "DUPLICATE_ACTIVE_APPLICATION"
    )
      continue;
    expect(response.status(), await response.text()).toBe(201);
    return (await response.json()).applicationId as string;
  }
  throw new Error("Could not find an unused synthetic application time slot");
}
async function assignedTask(context: BrowserContext, app: string) {
  for (let page = 1; page <= 100; page++) {
    const response = await context.request.get(
      `${base}/api/v1/m2/approval/tasks?pageSize=100&page=${page}`,
    );
    expect(response.status()).toBe(200);
    const data = await response.json();
    const task = data.items.find(
      (item: { application_id: string }) => item.application_id === app,
    );
    if (task) return task;
    if (page * 100 >= data.total) break;
  }
  throw new Error(
    "Expected current assigned task was not found in paginated inbox",
  );
}
test("two levels, ownership, processed list and pending resource confirmation", async ({
  browser,
}) => {
  const a = await browser.newContext(),
    b = await browser.newContext(),
    c = await browser.newContext();
  try {
    await login(a, "member", process.env.APP_DEMO_PASSWORD);
    await login(b, "m2_reviewer_b", process.env.APPROVAL_B_PASSWORD);
    await login(c, "m2_reviewer_c", process.env.APPROVAL_C_PASSWORD);
    const app = await createApplication(a);
    const list = await (
      await b.request.get(`${base}/api/v1/m2/approval/tasks`)
    ).json();
    let first = list.items.find(
      (item: { application_id: string }) => item.application_id === app,
    );
    first ??= await assignedTask(b, app);
    expect(first).toBeTruthy();
    expect(
      (
        await c.request.get(`${base}/api/v1/m2/approval/tasks/${first.task_id}`)
      ).status(),
    ).toBe(404);
    const foreignCsrf = await (
      await c.request.get(`${base}/api/v1/auth/csrf`)
    ).json();
    expect(
      (
        await c.request.post(
          `${base}/api/v1/m2/approval/tasks/${first.task_id}/decision`,
          {
            headers: { "X-CSRF-TOKEN": foreignCsrf.token },
            data: {
              decision: "APPROVED",
              comment: "越权尝试",
              requestId: randomUUID(),
            },
          },
        )
      ).status(),
    ).toBe(404);
    expect(
      (
        await c.request.post(
          `${base}/api/v1/m2/approval/tasks/${first.task_id}/decision`,
          {
            data: {
              decision: "APPROVED",
              comment: "缺少CSRF",
              requestId: randomUUID(),
            },
          },
        )
      ).status(),
    ).toBe(403);
    const before = await (
      await c.request.get(`${base}/api/v1/m2/approval/tasks`)
    ).json();
    expect(
      before.items.some(
        (item: { application_id: string }) => item.application_id === app,
      ),
    ).toBe(false);
    const page = await b.newPage();
    await page.route("**/m3/fault-advisories?*", (route) =>
      route.fulfill({
        json: [
          {
            roomCode: room,
            faultSummary: "投影仪无信号",
            reportedAt: "2026-12-12T08:20:00+08:00",
          },
        ],
      }),
    );
    await page.goto(`/app/m2/approval/tasks/${first.task_id}`);
    await expect(page.getByLabel("教室报修")).toContainText("投影仪无信号");
    await expect(
      page.getByRole("heading", { name: "审批处理", exact: true }),
    ).toBeVisible();
    await page.getByLabel("本次审批意见", { exact: false }).fill("初审同意");
    await page.getByRole("button", { name: "通过", exact: true }).click();
    await page.getByRole("button", { name: "确认提交", exact: true }).click();
    await expect(
      page.getByRole("status").filter({ hasText: "第 2 级" }),
    ).toBeVisible();
    const secondList = await (
      await c.request.get(`${base}/api/v1/m2/approval/tasks`)
    ).json();
    let second = secondList.items.find(
      (item: { application_id: string }) => item.application_id === app,
    );
    second ??= await assignedTask(c, app);
    expect(second).toBeTruthy();
    const secondPage = await c.newPage();
    await secondPage.goto(`/app/m2/approval/tasks/${second.task_id}`);
    await expect(
      secondPage.getByText("初审同意", { exact: true }),
    ).toBeVisible();
    await secondPage.getByRole("button", { name: "通过", exact: true }).click();
    await secondPage
      .getByRole("button", { name: "确认提交", exact: true })
      .click();
    await expect(
      secondPage.getByRole("status").filter({ hasText: "审批已完成" }),
    ).toContainText("等待资源确认");
    await expect(
      secondPage.getByRole("button", { name: "通过", exact: true }),
    ).toHaveCount(0);
    await secondPage.getByRole("link", { name: "返回待办列表" }).click();
    await expect(
      secondPage.getByRole("heading", { name: "审批待办", exact: true }),
    ).toBeVisible();
    await expect(
      secondPage.getByText(second.application_no, { exact: true }),
    ).toHaveCount(0);
    await secondPage.setViewportSize({ width: 375, height: 812 });
    const filter = secondPage.getByRole("combobox", { name: "任务状态" });
    await filter.focus();
    await filter.press("Enter");
    await expect(
      secondPage.getByRole("option", { name: "待处理" }),
    ).toBeVisible();
    await filter.press("ArrowDown");
    const processedPage = (page: number) =>
      secondPage.waitForResponse((response) => {
        const url = new URL(response.url());
        return (
          url.pathname === "/api/v1/m2/approval/tasks" &&
          url.searchParams.get("status") === "PROCESSED" &&
          url.searchParams.get("page") === String(page)
        );
      });
    const initial = processedPage(1);
    await filter.press("Enter");
    let processed = await (await initial).json();
    // Processed tasks use deadline order, so a new task can be on a later page.
    while (
      !processed.items.some(
        (item: { task_id: string }) => item.task_id === second.task_id,
      ) &&
      processed.page * processed.pageSize < processed.total
    ) {
      const next = processedPage(processed.page + 1);
      await secondPage.getByRole("button", { name: "下一页" }).click();
      processed = await (await next).json();
    }
    await expect(
      secondPage.locator("article").filter({ hasText: second.activity_name }),
    ).toBeVisible();
    expect(
      await secondPage.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
    expect(
      (await a.request.get(`${base}/api/v1/m2/approval/tasks`)).status(),
    ).toBe(403);
  } finally {
    await a.close();
    await b.close();
    await c.close();
  }
});
for (const level of [1, 2])
  test(`level ${level} rejection requires reason and terminates chain`, async ({
    browser,
  }) => {
    const a = await browser.newContext(),
      b = await browser.newContext(),
      c = await browser.newContext();
    try {
      await login(a, "member", process.env.APP_DEMO_PASSWORD);
      await login(b, "m2_reviewer_b", process.env.APPROVAL_B_PASSWORD);
      await login(c, "m2_reviewer_c", process.env.APPROVAL_C_PASSWORD);
      const app = await createApplication(a);
      let context = b;
      let list = await (
        await b.request.get(`${base}/api/v1/m2/approval/tasks`)
      ).json();
      let task = list.items.find(
        (i: { application_id: string }) => i.application_id === app,
      );
      task ??= await assignedTask(b, app);
      if (level === 2) {
        const token = await (
          await b.request.get(`${base}/api/v1/auth/csrf`)
        ).json();
        expect(
          (
            await b.request.post(
              `${base}/api/v1/m2/approval/tasks/${task.task_id}/decision`,
              {
                headers: { "X-CSRF-TOKEN": token.token },
                data: {
                  decision: "APPROVED",
                  comment: "初审通过",
                  requestId: randomUUID(),
                },
              },
            )
          ).status(),
        ).toBe(200);
        context = c;
        list = await (
          await c.request.get(`${base}/api/v1/m2/approval/tasks`)
        ).json();
        task = list.items.find(
          (i: { application_id: string }) => i.application_id === app,
        );
      }
      task ??= await assignedTask(context, app);
      const page = await context.newPage();
      await page.goto(`/app/m2/approval/tasks/${task.task_id}`);
      await page.getByRole("button", { name: "驳回", exact: true }).click();
      await expect(page.getByRole("alert")).toContainText("驳回须填写原因");
      await page
        .getByLabel("本次审批意见", { exact: false })
        .fill("场地用途不符");
      await page.getByRole("button", { name: "驳回", exact: true }).click();
      await page.getByRole("button", { name: "确认提交", exact: true }).click();
      await expect(
        page.getByRole("status").filter({ hasText: "已驳回" }),
      ).toBeVisible();
      await expect(
        page
          .getByRole("list", { name: "审批历史" })
          .getByText("场地用途不符", { exact: true }),
      ).toBeVisible();
      await expect(
        page.getByRole("button", { name: "通过", exact: true }),
      ).toHaveCount(0);
    } finally {
      await a.close();
      await b.close();
      await c.close();
    }
  });

test("applicant list filters, pagination, full details and withdrawal", async ({
  browser,
}) => {
  test.setTimeout(90000);
  const context = await browser.newContext();
  try {
    await login(context, "member", process.env.APP_DEMO_PASSWORD);
    const app = await createApplication(context);
    for (let n = 0; n < 20; n++) await createApplication(context);
    const ownDetail = await (
      await context.request.get(
        `${base}/api/v1/m2/approval/applications/${app}`,
      )
    ).json();
    const page = await context.newPage();
    await page.goto("/app/m2/approval/applications");
    await expect(
      page.getByRole("heading", { name: "我的申请", exact: true }),
    ).toBeVisible();
    await expect(
      page.getByRole("button", { name: "下一页", exact: true }),
    ).toBeEnabled();
    await page.getByRole("button", { name: "下一页", exact: true }).click();
    await expect(page.getByText(/第 2 \/ \d+ 页，共 \d+ 项/)).toBeVisible();
    const keyword = page.getByLabel("教室编号", { exact: true });
    const search = page.getByRole("button", { name: "搜索", exact: true });
    const requests: URL[] = [];
    page.on("request", (request) => {
      const url = new URL(request.url());
      if (url.pathname === "/api/v1/m2/approval/applications")
        requests.push(url);
    });
    await keyword.fill("no-such-room");
    await expect(page.getByText(/第 2 \/ \d+ 页，共 \d+ 项/)).toBeVisible();
    expect(requests).toHaveLength(0);
    await search.click();
    await expect(page.getByText("没有符合条件的申请")).toBeVisible();
    expect(requests).toHaveLength(1);
    await expect(page.getByText(/第 1 \/ 1 页，共 0 项/)).toBeVisible();
    await keyword.fill(" " + room!.toLowerCase() + " ");
    await keyword.press("Enter");
    await expect(page.locator("article")).toHaveCount(20);
    await keyword.fill("not-applied");
    await page.getByRole("button", { name: "下一页", exact: true }).click();
    await expect(page.getByText(/第 2 \/ \d+ 页，共 \d+ 项/)).toBeVisible();
    await expect
      .poll(() => requests.at(-1)?.searchParams.get("page"))
      .toBe("2");
    expect(requests.at(-1)?.searchParams.get("roomKeyword")).toBe(
      room!.toLowerCase(),
    );
    await page.getByRole("button", { name: "清除筛选" }).click();
    await expect(keyword).toHaveValue("");
    await chooseStatus(page, "待审批");
    await expect(page.getByText(/第 1 \/ \d+ 页，共 \d+ 项/)).toBeVisible();
    const today = new Intl.DateTimeFormat("en-CA", {
      timeZone: "Asia/Shanghai",
    }).format(new Date());
    await page.getByLabel("提交开始日期", { exact: true }).fill("2099-01-01");
    await page.getByLabel("提交结束日期", { exact: true }).fill(today);
    await search.click();
    await expect(page.getByRole("alert")).toContainText(
      "提交开始日期不能晚于结束日期",
    );
    await expect(page.locator("article").first()).toBeVisible();
    await page.getByLabel("提交开始日期", { exact: true }).fill(today);
    await search.click();
    await expect
      .poll(() => requests.at(-1)?.searchParams.get("submittedTo"))
      .toBe(today);
    expect(requests.at(-1)?.searchParams.get("status")).toBe("PENDING_REVIEW");
    await expect(page.getByRole("alert")).toHaveCount(0);
    let attempted = false;
    await page.route("**/m3/fault-advisories?*", (route) => {
      if (!attempted) {
        attempted = true;
        return route.fulfill({ status: 503 });
      }
      return route.fulfill({
        json: [
          {
            roomCode: room,
            faultSummary: "灯管故障",
            reportedAt: "2026-12-12T08:20:00+08:00",
          },
        ],
      });
    });
    await page.goto(`/app/m2/approval/applications/${app}`);
    await page.getByRole("button", { name: "重试查询报修" }).click();
    await expect(page.getByLabel("教室报修")).toContainText("灯管故障");
    await expect(
      page.getByRole("heading", { name: "申请详情", exact: true }),
    ).toBeVisible();
    await expect(
      page.getByText(ownDetail.application.activity_name, { exact: true }),
    ).toBeVisible();
    await expect(page.getByRole("list", { name: "审批历史" })).toContainText(
      "提交申请",
    );
    const pendingTag = page
      .getByRole("status")
      .filter({ hasText: "待审批" })
      .locator(".el-tag");
    await expect(pendingTag).toHaveClass(/el-tag--warning/);
    await expect(pendingTag).not.toHaveCSS(
      "background-color",
      "rgba(0, 0, 0, 0)",
    );
    await page.getByRole("button", { name: "撤回申请", exact: true }).click();
    const dialog = page.getByRole("dialog", { name: "确认撤回", exact: true });
    await expect(dialog).toBeVisible();
    const overlay = page.locator(".el-overlay").filter({ has: dialog });
    await expect(overlay).toHaveCSS("position", "fixed");
    await expect(overlay).not.toHaveCSS("background-color", "rgba(0, 0, 0, 0)");
    await expect
      .poll(async () => {
        const box = await dialog.boundingBox();
        const viewport = page.viewportSize()!;
        return (
          !!box &&
          Math.abs(box.x + box.width / 2 - viewport.width / 2) < 4 &&
          Math.abs(box.y + box.height / 2 - viewport.height / 2) < 4
        );
      })
      .toBe(true);
    const overlayBox = await overlay.boundingBox();
    expect(overlayBox?.width).toBe(page.viewportSize()!.width);
    expect(overlayBox?.height).toBe(page.viewportSize()!.height);
    await page.screenshot({ path: ".local/approval-withdraw-modal.png" });
    await page.getByRole("button", { name: "取消", exact: true }).click();
    await expect(
      page.getByRole("button", { name: "确认撤回", exact: true }),
    ).toBeHidden();
    await expect(
      page.getByRole("button", { name: "撤回申请", exact: true }),
    ).toBeVisible();
    await page.getByRole("button", { name: "撤回申请", exact: true }).click();
    await page.getByRole("button", { name: "确认撤回", exact: true }).click();
    await expect(
      page.getByRole("status").filter({ hasText: "已撤回" }),
    ).toBeVisible();
    const withdrawnTag = page
      .getByRole("status")
      .filter({ hasText: "已撤回" })
      .locator(".el-tag");
    await expect(withdrawnTag).toHaveClass(/el-tag--info/);
    await expect(withdrawnTag).not.toHaveCSS(
      "background-color",
      "rgba(0, 0, 0, 0)",
    );
    await expect(page.getByRole("region", { name: "终止说明" })).toContainText(
      "申请人主动撤回",
    );
    await expect(
      page.getByRole("button", { name: "撤回申请", exact: true }),
    ).toHaveCount(0);
    await page.reload();
    await expect(
      page.getByRole("status").filter({ hasText: "已撤回" }),
    ).toBeVisible();
    await page.getByRole("link", { name: "返回申请列表" }).click();
    await chooseStatus(page, "已撤回");
    const card = page.locator("article").filter({
      has: page.getByRole("heading", {
        name: ownDetail.application.activity_name,
        exact: true,
      }),
    });
    await expect(card).toBeVisible();
    await expect(
      card.getByRole("button", { name: "撤回申请", exact: true }),
    ).toHaveCount(0);
    await page.getByLabel("提交开始日期", { exact: true }).fill("2026-10-27");
    await page.getByLabel("提交结束日期", { exact: true }).fill("2026-10-26");
    await search.click();
    await expect(page.getByRole("alert")).toContainText(
      "开始日期不能晚于结束日期",
    );
    await page.getByRole("button", { name: "清除筛选" }).click();
    await expect(page.getByRole("alert")).toHaveCount(0);
  } finally {
    await context.close();
  }
});

test("list withdrawal removes pending item and rejects a foreign applicant", async ({
  browser,
}) => {
  const a = await browser.newContext(),
    b = await browser.newContext();
  try {
    await login(a, "member", process.env.APP_DEMO_PASSWORD);
    await login(b, "m2_reviewer_b", process.env.APPROVAL_B_PASSWORD);
    const app = await createApplication(a);
    const detail = await (
      await a.request.get(`${base}/api/v1/m2/approval/applications/${app}`)
    ).json();
    expect(
      (
        await b.request.get(`${base}/api/v1/m2/approval/applications/${app}`)
      ).status(),
    ).toBe(404);
    const token = await (
      await b.request.get(`${base}/api/v1/auth/csrf`)
    ).json();
    expect(
      (
        await b.request.post(
          `${base}/api/v1/m2/approval/applications/${app}/withdraw`,
          {
            headers: { "X-CSRF-TOKEN": token.token },
            data: { requestId: randomUUID() },
          },
        )
      ).status(),
    ).toBe(404);
    const page = await a.newPage();
    await page.goto("/app/m2/approval/applications");
    await chooseStatus(page, "待审批");
    const card = page.locator("article").filter({
      has: page.getByRole("heading", {
        name: detail.application.activity_name,
        exact: true,
      }),
    });
    await card.getByRole("button", { name: "撤回申请", exact: true }).click();
    await page.getByRole("button", { name: "确认撤回", exact: true }).click();
    await expect(card).toHaveCount(0);
    await chooseStatus(page, "已撤回");
    await expect(card).toBeVisible();
  } finally {
    await a.close();
    await b.close();
  }
});

test("reviewer refreshes a stale task after the applicant withdraws", async ({
  browser,
}) => {
  const a = await browser.newContext(),
    b = await browser.newContext();
  try {
    await login(a, "member", process.env.APP_DEMO_PASSWORD);
    await login(b, "m2_reviewer_b", process.env.APPROVAL_B_PASSWORD);
    const app = await createApplication(a);
    const task = await assignedTask(b, app);
    const page = await b.newPage();
    await page.goto(`/app/m2/approval/tasks/${task.task_id}`);
    const approve = page.getByRole("button", { name: "通过", exact: true });
    await expect(approve).toBeVisible();
    const csrf = await (await a.request.get(`${base}/api/v1/auth/csrf`)).json();
    const response = await a.request.post(
      `${base}/api/v1/m2/approval/applications/${app}/withdraw`,
      {
        headers: { "X-CSRF-TOKEN": csrf.token },
        data: { requestId: randomUUID() },
      },
    );
    expect(response.status()).toBe(200);
    await approve.click();
    await page.getByRole("button", { name: "确认提交", exact: true }).click();
    await expect(page.getByRole("alert")).toContainText("任务已处理");
    await expect(
      page.getByRole("status").filter({ hasText: "已撤回" }),
    ).toBeVisible();
    await expect(approve).toHaveCount(0);
  } finally {
    await a.close();
    await b.close();
  }
});
test("withdrawal is refused after first approval, including a stale open page", async ({
  browser,
}) => {
  const a = await browser.newContext(),
    b = await browser.newContext(),
    c = await browser.newContext();
  try {
    await login(a, "member", process.env.APP_DEMO_PASSWORD);
    await login(b, "m2_reviewer_b", process.env.APPROVAL_B_PASSWORD);
    await login(c, "m2_reviewer_c", process.env.APPROVAL_C_PASSWORD);
    const app = await createApplication(a);
    const page = await a.newPage();
    await page.goto(`/app/m2/approval/applications/${app}`);
    await expect(
      page.getByRole("button", { name: "撤回申请", exact: true }),
    ).toBeVisible();
    for (const [index, context] of [b, c].entries()) {
      const task = await assignedTask(context, app);
      const token = await (
        await context.request.get(`${base}/api/v1/auth/csrf`)
      ).json();
      expect(
        (
          await context.request.post(
            `${base}/api/v1/m2/approval/tasks/${task.task_id}/decision`,
            {
              headers: { "X-CSRF-TOKEN": token.token },
              data: {
                decision: "APPROVED",
                comment: "测试同意",
                requestId: randomUUID(),
              },
            },
          )
        ).status(),
      ).toBe(200);
      if (index === 0) {
        // The page still shows its pre-approval snapshot; the server must refuse it.
        await page
          .getByRole("button", { name: "撤回申请", exact: true })
          .click();
        await page
          .getByRole("button", { name: "确认撤回", exact: true })
          .click();
        await expect(page.getByRole("alert")).toContainText("仅第一级尚未通过");
        await expect(
          page.getByRole("status").filter({ hasText: "第 2 级" }),
        ).toBeVisible();
      } else {
        await page.reload();
        await expect(
          page.getByRole("status").filter({ hasText: "审批已完成" }),
        ).toContainText("等待资源确认");
      }
      await expect(
        page.getByRole("button", { name: "撤回申请", exact: true }),
      ).toHaveCount(0);
      const csrf = await (
        await a.request.get(`${base}/api/v1/auth/csrf`)
      ).json();
      const denied = await a.request.post(
        `${base}/api/v1/m2/approval/applications/${app}/withdraw`,
        {
          headers: { "X-CSRF-TOKEN": csrf.token },
          data: { requestId: randomUUID() },
        },
      );
      expect(denied.status()).toBe(409);
      expect((await denied.json()).code).toBe("WITHDRAWAL_NOT_ALLOWED");
      const detail = await (
        await a.request.get(`${base}/api/v1/m2/approval/applications/${app}`)
      ).json();
      expect(detail.application.can_withdraw).toBe(false);
      expect(detail.application.approval_status).toBe(
        index === 0 ? "PENDING_REVIEW" : "CONFIRMING",
      );
      expect(
        detail.history.some(
          (item: { action: string }) => item.action === "WITHDRAWN",
        ),
      ).toBe(false);
    }
    await page.getByRole("link", { name: "返回申请列表" }).click();
    await chooseStatus(page, "等待资源确认");
    const detail = await (
      await a.request.get(`${base}/api/v1/m2/approval/applications/${app}`)
    ).json();
    const card = page.locator("article").filter({
      has: page.getByRole("heading", {
        name: detail.application.activity_name,
        exact: true,
      }),
    });
    await expect(card).toBeVisible();
    await expect(
      card.getByRole("button", { name: "撤回申请", exact: true }),
    ).toHaveCount(0);
  } finally {
    await a.close();
    await b.close();
    await c.close();
  }
});
