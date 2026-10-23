import { afterEach, beforeEach, describe, expect, it } from "vitest";
import type { AxiosAdapter, AxiosResponse } from "axios";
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
});
