import { describe, expect, it } from "vitest";
import {
  campusTime,
  defaultDate,
  isUuid,
  reasonLabels,
  windowError,
} from "../src/features/m2/helpers";

describe("M2 rules", () => {
  it("uses Shanghai calendar independent of browser timezone", () => {
    expect(defaultDate(new Date("2030-01-01T17:00:00Z"))).toBe("2030-01-03");
    expect(campusTime("2030-01-02", 9)).toBe("2030-01-02T09:00:00+08:00");
  });
  it("accepts one to four whole hours on the same date", () => {
    expect(windowError("2030-01-02", 9, 10, 0)).toBe("");
    expect(windowError("2030-01-02", 9, 13, 0)).toBe("");
  });
  it.each([
    [9, 9],
    [9, 14],
    [9.5, 10],
    [-1, 1],
    [23, 24],
  ])("rejects invalid range %s to %s", (start, end) => {
    expect(windowError("2030-01-02", start, end, 0)).not.toBe("");
  });
  it("rejects a past start", () => {
    expect(windowError("2020-01-01", 9, 10)).not.toBe("");
  });
  it("requires a full UUID for recovery", () => {
    expect(isUuid("f8294b62-f6d7-4325-8265-79ccf16266a1")).toBe(true);
    expect(isUuid("1-1-1-1-1")).toBe(false);
    expect(isUuid(["x"])).toBe(false);
  });
  it("explains every server availability reason", () => {
    expect(Object.keys(reasonLabels)).toHaveLength(11);
    expect(reasonLabels.PERSONAL_BOOKING_CONFLICT).toContain("个人");
    expect(reasonLabels.PENDING_APPLICATION).toContain("仍可申请");
    expect(reasonLabels.PAST_TIME).toContain("已过去");
    expect(reasonLabels.CROSS_DAY_WINDOW).toContain("跨日");
  });
});
