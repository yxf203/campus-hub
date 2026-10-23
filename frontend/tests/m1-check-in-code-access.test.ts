import axios from "axios";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { getDailyCheckInCode } from "../src/features/m1/api/booking";
import {
  loadDailyCheckInCode,
  shouldShowDailyCodePermissionNotice,
} from "../src/features/m1/checkInCodeAccess";

vi.mock("../src/features/m1/api/booking", () => ({
  getDailyCheckInCode: vi.fn(),
}));

const getDailyCode = vi.mocked(getDailyCheckInCode);

beforeEach(() => {
  vi.resetAllMocks();
});

describe("daily check-in code access", () => {
  it("hides the permission notice after the booking is checked in", () => {
    expect(shouldShowDailyCodePermissionNotice(true, true)).toBe(false);
  });

  it("keeps the permission notice visible while the booking is not checked in", () => {
    expect(shouldShowDailyCodePermissionNotice(true, false)).toBe(true);
  });

  it("treats a forbidden code lookup as an instruction to obtain the room code", async () => {
    getDailyCode.mockRejectedValueOnce(
      Object.assign(new Error("Forbidden"), {
        isAxiosError: true,
        response: {
          status: 403,
          data: { message: "你没有管理此 M1 资源的权限" },
        },
      }),
    );

    const result = await loadDailyCheckInCode("LIB-A");

    expect(result).toEqual({
      dailyCode: null,
      permissionDenied: true,
      error: "",
    });
  });

  it("keeps a service failure visible instead of treating it as a permission restriction", async () => {
    getDailyCode.mockRejectedValueOnce(
      new axios.AxiosError(
        "Request failed",
        "ERR_BAD_RESPONSE",
        undefined,
        undefined,
        {
          status: 503,
          statusText: "Service Unavailable",
          headers: {},
          config: { headers: new axios.AxiosHeaders() },
          data: { message: "签到服务暂时不可用" },
        },
      ),
    );

    const result = await loadDailyCheckInCode("LIB-A");

    expect(result.permissionDenied).toBe(false);
    expect(result.error).toBe("签到服务暂时不可用");
  });
});
