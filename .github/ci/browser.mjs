// Run only against fresh databases created by database.sh on this job's runner.
import { spawn, execFileSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { closeSync, mkdirSync, openSync, readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { createServer } from "node:net";
import { setTimeout as delay } from "node:timers/promises";

const suite = process.argv[2];
const notifications = suite === "notifications";
if (!["campus", "approval", "notifications"].includes(suite)) {
  throw new Error("Choose campus, approval or notifications");
}
const db = notifications ? "campus_notification_test" : "campus_e2e";
const port = process.env.PGPORT || "5432";
const url = `jdbc:postgresql://127.0.0.1:${port}/${db}`;
const env = {
  ...process.env,
  DB_URL: url,
  M1_DB_URL: url,
  M3_DB_URL: url,
  CAMPUS_CI_FIXTURES: "1",
  M1_BOOTSTRAP_ADMIN_USERNAME: "member",
  M2_OCCUPANCY_MODE: "DISABLED",
  E2E_BASE_URL: "http://127.0.0.1:5173",
  PSQL: process.env.PSQL || "psql",
};
const secret = () => randomBytes(24).toString("hex");
if (notifications) {
  Object.assign(env, {
    M1_M2_TOKEN: secret(),
    M1_M3_TOKEN: secret(),
    M3_CSRF_SECRET: secret(),
    M3_NOTIFY_M2_TOKEN: secret(),
    M3_DB_USER: "campus_m3",
    M2_OCCUPANCY_MODE: "SUBMISSION_SNAPSHOT",
    M2_OCCUPANCY_URL:
      "http://127.0.0.1:8081/api/v1/m1/internal/occupancy-blocks/M2/{applicationId}",
    M2_M3_FAULT_EVENTS_URL:
      "http://127.0.0.1:8083/api/v1/m3/internal/fault-report-events",
    M2_FAULTS_POLLMS: "1000",
    M2_TEST_REAL_M3: "true",
    M1_BELL_DELAY_MS: "1000",
    NOTIFICATION_TEST_DB: db,
    NOTIFICATION_TEST_PORT: port,
  });
}

async function createRoom(room) {
  const { request } = createRequire(
    new URL("../../frontend/package.json", import.meta.url),
  )("@playwright/test");
  const client = await request.newContext({
    baseURL: env.E2E_BASE_URL,
    failOnStatusCode: true,
  });
  try {
    const auth = await (await client.get("/api/v1/auth/csrf")).json();
    await client.post("/api/v1/auth/login", {
      headers: { "X-CSRF-TOKEN": auth.token },
      form: { username: "member", password: env.APP_DEMO_PASSWORD },
    });
    await client.get("/api/v1/m1/me");
    const csrf = await (await client.get("/api/v1/m1/csrf")).json();
    await client.post("/api/v1/m1/admin/rooms", {
      headers: { [csrf.headerName]: csrf.token, Origin: env.E2E_BASE_URL },
      data: {
        buildingCode: "JA",
        roomCode: room,
        name: "审批联调教室",
        active: true,
        seatCount: 30,
        openingWindows: Array.from({ length: 7 }, (_, index) => ({
          dayOfWeek: index + 1,
          opensAt: "07:00",
          closesAt: "22:00",
        })),
      },
    });
  } finally {
    await client.dispose();
  }
}

async function seedReviewers() {
  const room = "JA901";
  await createRoom(room);
  const seat = room + "-01";
  const seedEnv = {
    ...env,
    PGPASSWORD: env.DB_MIGRATION_PASSWORD,
    APPROVAL_DEMO_ROOM: room,
  };
  const cp = readFileSync(
    "backend/m2-approval/target/ci-classpath.txt",
    "utf8",
  ).trim();
  for (const level of ["B", "C"]) {
    const password = secret();
    env[`APPROVAL_${level}_PASSWORD`] = password;
    seedEnv[`APPROVAL_HASH_${level}`] = execFileSync(
      "java",
      ["--class-path", cp, "scripts/java/ApprovalDemoPassword.java"],
      { env: { ...env, APPROVAL_DEMO_PASSWORD: password }, encoding: "utf8" },
    ).trim();
  }
  execFileSync(
    env.PSQL,
    [
      "-X",
      "-h",
      "127.0.0.1",
      "-p",
      port,
      "-U",
      env.DB_MIGRATION_USER,
      "-d",
      db,
      "-v",
      "ON_ERROR_STOP=1",
      "-v",
      "room=" + room,
      "-f",
      ".github/ci/approval-fixture.sql",
    ],
    { env: seedEnv, stdio: "inherit" },
  );
  if (notifications) {
    env.NOTIFICATION_E2E_ROOM = room;
    env.NOTIFICATION_E2E_SEAT = seat;
  } else {
    env.APPROVAL_E2E_ROOM = room;
  }
}

const children = [];
mkdirSync(".local/ci", { recursive: true });
function start(name, program, args, cwd = ".") {
  const log = openSync(`.local/ci/${name}.log`, "w");
  const child = spawn(program, args, { cwd, env, stdio: ["ignore", log, log] });
  closeSync(log);
  children.push(child);
}
function stop() {
  for (const child of children) if (child.exitCode === null) child.kill();
}
process.once("exit", stop);
process.once("SIGTERM", () => process.exit(143));
process.once("SIGINT", () => process.exit(130));

async function ready(path, status = 200) {
  for (let i = 0; i < 120; i++) {
    if (children.some((child) => child.exitCode !== null)) {
      throw new Error("A test service exited early. See .local/ci logs");
    }
    try {
      const result = await fetch(path, { signal: AbortSignal.timeout(1000) });
      await result.body?.cancel();
      if (result.status === status) return;
    } catch {
      /* service is starting */
    }
    await delay(500);
  }
  throw new Error(`Timeout waiting for ${path} (expected HTTP ${status})`);
}

try {
  for (const p of [5173, 8080, 8081, 8083]) {
    await new Promise((resolve, reject) => {
      const server = createServer();
      server.once("error", reject);
      server.listen(p, "127.0.0.1", () => server.close(resolve));
    });
  }
  for (const service of [
    "m2-approval",
    "m1-reservation",
    ...(notifications ? ["m3-maintenance"] : []),
  ]) {
    start(service, "java", [
      "-jar",
      `backend/${service}/target/${service}-0.1.0.jar`,
      "--spring.profiles.active=dev",
    ]);
  }
  start(
    "vite",
    process.execPath,
    ["node_modules/vite/bin/vite.js", "--host", "127.0.0.1"],
    "frontend",
  );
  await Promise.all([
    ready("http://127.0.0.1:8080/api/v1/system/health"),
    ready("http://127.0.0.1:8081/api/v1/m1/csrf", 401),
    ready(env.E2E_BASE_URL),
    ...(notifications ? [ready("http://127.0.0.1:8083/api/v1/m3/health")] : []),
  ]);
  if (suite !== "campus") await seedReviewers();
  const args =
    suite === "campus"
      ? ["scripts/m2-local.mjs", "browser", "--confirm-database", db]
      : [
          "frontend/node_modules/@playwright/test/cli.js",
          "test",
          `m2-${suite}.spec.ts`,
          "--config",
          "frontend/playwright.config.ts",
        ];
  const tests = spawn(process.execPath, args, { env, stdio: "inherit" });
  children.push(tests);
  process.exitCode = await new Promise((resolve, reject) => {
    tests.once("error", reject);
    tests.once("exit", (code) => resolve(code ?? 1));
  });
} finally {
  stop();
}
