import { beforeEach, describe, expect, it, vi } from "vitest";
const client = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }));
vi.mock("../src/shared/api/client", () => ({ api: client }));
import { report, accept, rate } from "../src/features/m3/api";
import type { WorkOrder } from "../src/features/m3/types";

describe("M3 HTTP mutations", () => {
  beforeEach(() => {
    vi.resetAllMocks();
  });
  it("sends its own CSRF and a stable idempotency key using the shared client", async () => {
    client.get.mockResolvedValue({ data: { token: "m3-token" } });
    client.post.mockResolvedValue({ data: { id: "order" } });
    const input = {
      roomCode: "TEST",
      title: "合成故障",
      description: "测试",
    };
    await report(input, "stable-key");
    expect(client.get).toHaveBeenCalledWith("/m3/csrf");
    expect(client.post).toHaveBeenCalledWith("/m3/work-orders", input, {
      headers: { "X-M3-CSRF": "m3-token", "Idempotency-Key": "stable-key" },
    });
  });
  it("refreshes expired M3 CSRF once and preserves the same idempotency key", async () => {
    client.get
      .mockResolvedValueOnce({ data: { token: "old" } })
      .mockResolvedValueOnce({ data: { token: "fresh" } });
    client.post
      .mockRejectedValueOnce({
        isAxiosError: true,
        response: { status: 403, data: { code: "M3_CSRF_INVALID" } },
      })
      .mockResolvedValueOnce({ data: { id: "order" } });
    await report(
      {
        roomCode: "TEST",
        title: "故障",
        description: "测试",
      },
      "same-key",
    );
    expect(client.post).toHaveBeenCalledTimes(2);
    expect(client.post.mock.calls[1][2].headers).toEqual({
      "X-M3-CSRF": "fresh",
      "Idempotency-Key": "same-key",
    });
  });
  it("does not automatically repeat an uncertain business mutation", async () => {
    client.get.mockResolvedValue({ data: { token: "token" } });
    client.post.mockRejectedValue(new Error("network timeout"));
    await expect(
      report(
        {
          roomCode: "TEST",
          title: "故障",
          description: "测试",
        },
        "same-key",
      ),
    ).rejects.toThrow("network timeout");
    expect(client.post).toHaveBeenCalledTimes(1);
  });
  it("sends acceptance with the current version and the chosen evaluation", async () => {
    client.get.mockResolvedValue({ data: { token: "m3-token" } });
    client.post.mockResolvedValue({ data: { id: "order" } });
    const order = {
      id: "11111111-1111-4111-8111-111111111111",
      version: 6,
    } as WorkOrder;
    await accept(order, {
      passed: true,
      rating: 5,
      evaluation: "处理及时",
    });
    expect(client.post).toHaveBeenCalledWith(
      "/m3/work-orders/11111111-1111-4111-8111-111111111111/acceptance",
      {
        passed: true,
        rating: 5,
        evaluation: "处理及时",
        expectedVersion: 6,
      },
      { headers: { "X-M3-CSRF": "m3-token" } },
    );
  });
  it("submits the dispatcher rating as a separate versioned request", async () => {
    client.get.mockResolvedValue({ data: { token: "m3-token" } });
    client.post.mockResolvedValue({ data: { id: "order" } });
    const order = {
      id: "11111111-1111-4111-8111-111111111111",
      version: 7,
    } as WorkOrder;
    await rate(order, 4);
    expect(client.post).toHaveBeenCalledWith(
      "/m3/work-orders/11111111-1111-4111-8111-111111111111/rating",
      { rating: 4, expectedVersion: 7 },
      { headers: { "X-M3-CSRF": "m3-token" } },
    );
  });
});
