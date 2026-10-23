import { describe, expect, it } from "vitest";
import { cancellationNotice } from "../src/features/m1/cancellationNotice";

describe("booking cancellation notice", () => {
  it("treats equivalent timestamps with different offsets as the same instant", () => {
    expect(
      cancellationNotice("2026-10-23T03:00:00Z", "2026-10-23T11:00:00+08:00"),
    ).toBe("预约已取消。");
  });

  it("reports released time only when cancellation shortened the booking", () => {
    expect(
      cancellationNotice("2026-10-23T02:00:00Z", "2026-10-23T03:00:00Z"),
    ).toBe("已取消预约，后续时段已释放。");
  });
});
