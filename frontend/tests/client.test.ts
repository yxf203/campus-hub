import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { AxiosError, type AxiosAdapter, type AxiosResponse } from "axios";
import { api, clearCsrf } from "../src/shared/api/client";

describe("shared API CSRF routing", () => {
  const originalAdapter = api.defaults.adapter;
  const calls: { url: string; headers: unknown }[] = [];

  beforeEach(() => {
    calls.length = 0;
    clearCsrf();
    api.defaults.adapter = (async (config) => {
      calls.push({ url: config.url ?? "", headers: config.headers });
      const data =
        config.url === "/m1/csrf"
          ? { token: "m1-test-token", headerName: "X-M1-CSRF" }
          : { token: "identity-test-token", headerName: "X-CSRF-TOKEN" };
      return {
        data,
        status: 200,
        statusText: "OK",
        headers: {},
        config,
      } as AxiosResponse;
    }) as AxiosAdapter;
  });

  afterEach(() => {
    api.defaults.adapter = originalAdapter;
    clearCsrf();
  });

  it("uses the M1 CSRF endpoint and header for M1 writes", async () => {
    await api.post("/m1/admin/rooms", { roomCode: "LIB-A" });

    expect(calls.map((call) => call.url)).toEqual([
      "/m1/csrf",
      "/m1/admin/rooms",
    ]);
    const write = calls[1].headers as { get(name: string): string | undefined };
    expect(write.get("X-M1-CSRF")).toBe("m1-test-token");
    expect(write.get("X-CSRF-TOKEN")).toBeUndefined();
  });

  it("keeps identity writes on the identity CSRF endpoint", async () => {
    await api.post("/auth/logout");

    expect(calls.map((call) => call.url)).toEqual([
      "/auth/csrf",
      "/auth/logout",
    ]);
    const write = calls[1].headers as { get(name: string): string | undefined };
    expect(write.get("X-CSRF-TOKEN")).toBe("identity-test-token");
    expect(write.get("X-M1-CSRF")).toBeUndefined();
  });

  it("refreshes a stale M1 CSRF token and retries once on CSRF_INVALID", async () => {
    let csrfCalls = 0;
    let writeAttempts = 0;
    api.defaults.adapter = (async (config) => {
      calls.push({ url: config.url ?? "", headers: config.headers });
      if (config.url === "/m1/csrf") {
        csrfCalls += 1;
        return {
          data: {
            token: csrfCalls === 1 ? "stale-m1-token" : "fresh-m1-token",
            headerName: "X-M1-CSRF",
          },
          status: 200,
          statusText: "OK",
          headers: {},
          config,
        } as AxiosResponse;
      }
      writeAttempts += 1;
      if (writeAttempts === 1) {
        throw new AxiosError(
          "Request failed with status code 403",
          "ERR_BAD_REQUEST",
          config,
          null,
          {
            data: { code: "CSRF_INVALID", message: "expired" },
            status: 403,
            statusText: "Forbidden",
            headers: {},
            config,
          },
        );
      }
      return {
        data: { ok: true },
        status: 200,
        statusText: "OK",
        headers: {},
        config,
      } as AxiosResponse;
    }) as AxiosAdapter;

    const response = await api.post("/m1/admin/rooms", { roomCode: "LIB-A" });

    expect(response.status).toBe(200);
    expect(calls.map((call) => call.url)).toEqual([
      "/m1/csrf",
      "/m1/admin/rooms",
      "/m1/csrf",
      "/m1/admin/rooms",
    ]);
    const retry = calls[3].headers as { get(name: string): string | undefined };
    expect(retry.get("X-M1-CSRF")).toBe("fresh-m1-token");
  });
});
