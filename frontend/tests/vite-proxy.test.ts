import { describe, expect, it } from "vitest";
import { createApiProxy } from "../vite.config";

describe("development API proxy targets", () => {
  it("keeps identity and M1 requests on their separate backend services", () => {
    expect(createApiProxy({})).toEqual({
      "/api/v1/m3": "http://127.0.0.1:8083",
      "/api/v1/m1": "http://127.0.0.1:8081",
      "/api": "http://127.0.0.1:8080",
    });
  });

  it("allows isolated local test ports without changing the route split", () => {
    expect(
      createApiProxy({
        IDENTITY_API_PROXY_TARGET: "http://127.0.0.1:18080",
        M1_API_PROXY_TARGET: "http://127.0.0.1:18081",
        M3_API_PROXY_TARGET: "http://127.0.0.1:18083",
      }),
    ).toEqual({
      "/api/v1/m3": "http://127.0.0.1:18083",
      "/api/v1/m1": "http://127.0.0.1:18081",
      "/api": "http://127.0.0.1:18080",
    });
  });
});
