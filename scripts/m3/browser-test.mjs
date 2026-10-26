import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import {
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  openSync,
} from "node:fs";
import { createServer } from "node:net";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const backend = join(root, "backend/m3-maintenance");
const frontend = join(root, "frontend");
const logDir = join(root, ".local/m3");
mkdirSync(logDir, { recursive: true });
const javaHome =
  process.env.JAVA_HOME ??
  (existsSync(join(root, ".tools"))
    ? readdirSync(join(root, ".tools"), { withFileTypes: true })
    : []
  )
    .filter((entry) => entry.isDirectory() && entry.name.startsWith("jdk-"))
    .map((entry) => join(root, ".tools", entry.name, "Contents/Home"))
    .find((path) => existsSync(join(path, "bin/java")));
const java = javaHome ? join(javaHome, "bin/java") : "java";
const classpathFile = join(backend, "target/test-classpath.txt");
if (!existsSync(classpathFile))
  throw new Error(
    "First run Maven test-compile dependency:build-classpath -Dmdep.outputFile=target/test-classpath.txt",
  );
const env = {
  ...process.env,
  M3_E2E_PASSWORD: randomBytes(24).toString("base64url"),
  M3_FRONTEND_PORT: "15173",
  M3_API_PROXY_TARGET: "http://127.0.0.1:18083",
  M1_API_PROXY_TARGET: "http://127.0.0.1:18081",
  IDENTITY_API_PROXY_TARGET: "http://127.0.0.1:18080",
};
const children = [];
const stop = () =>
  children.forEach((child) => {
    if (child.exitCode === null) child.kill("SIGTERM");
  });
process.on("SIGINT", () => {
  stop();
  process.exit(130);
});
process.on("SIGTERM", () => {
  stop();
  process.exit(143);
});
process.on("exit", stop);
function start(command, args, cwd, logName) {
  const fd = openSync(join(logDir, logName), "w");
  const child = spawn(command, args, { cwd, env, stdio: ["ignore", fd, fd] });
  child.on("error", (error) => {
    console.error(error.message);
    stop();
    process.exit(1);
  });
  children.push(child);
  return child;
}
async function free(port) {
  await new Promise((done, reject) => {
    const server = createServer();
    server.once("error", () =>
      reject(
        new Error(`Port ${port} is busy; no existing process was stopped.`),
      ),
    );
    server.listen(port, "127.0.0.1", () => server.close(done));
  });
}
async function ready(url) {
  for (let i = 0; i < 120; i++) {
    if (children.some((child) => child.exitCode !== null))
      throw new Error(
        "A fixture process exited; inspect .local/m3 and backend/m3-maintenance/target/m3-browser logs",
      );
    try {
      if ((await fetch(url, { signal: AbortSignal.timeout(1000) })).ok) return;
    } catch {}
    await new Promise((done) => setTimeout(done, 500));
  }
  throw new Error(`Startup timed out: ${url}`);
}
try {
  for (const port of [15173, 18080, 18081, 18083]) await free(port);
  const separator = process.platform === "win32" ? ";" : ":";
  const classpath = [
    "target/test-classes",
    "target/classes",
    readFileSync(classpathFile, "utf8").trim(),
  ].join(separator);
  start(
    java,
    ["-cp", classpath, "edu.campus.maintenance.M3BrowserFixture"],
    backend,
    "browser-fixture.log",
  );
  await ready("http://127.0.0.1:18083/api/v1/m3/health");
  start(
    process.execPath,
    ["node_modules/vite/bin/vite.js", "--config", "vite.m3.config.ts"],
    frontend,
    "browser-vite.log",
  );
  await ready("http://127.0.0.1:15173");
  const test = spawn(
    process.execPath,
    [
      "node_modules/@playwright/test/cli.js",
      "test",
      "--config",
      "playwright.m3.config.ts",
    ],
    { cwd: frontend, env, stdio: "inherit" },
  );
  children.push(test);
  process.exitCode = await new Promise((done) => {
    test.once("error", () => done(1));
    test.once("exit", (code) => done(code ?? 1));
  });
} finally {
  stop();
}
