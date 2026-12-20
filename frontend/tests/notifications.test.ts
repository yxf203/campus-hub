import { beforeEach, describe, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";
const mocks = vi.hoisted(() => ({
  get: vi.fn(),
  identity: {
    user: { id: 1, permissions: ["m2:approval:read", "m3:access"] } as {
      id: number;
      permissions: string[];
    } | null,
  },
}));
vi.mock("../src/shared/api/client", () => ({ api: { get: mocks.get } }));
vi.mock("../src/features/identity/store", () => ({
  useIdentity: () => mocks.identity,
}));
import { useNotifications } from "../src/features/notifications/store";
beforeEach(() => {
  setActivePinia(createPinia());
  mocks.get.mockReset();
  mocks.identity.user = {
    id: 1,
    permissions: ["m2:approval:read", "m3:access"],
  };
});
describe("notification attention and account isolation", () => {
  it("keeps attention after all notices read until current tasks complete", async () => {
    let unread = 2,
      pending = 1,
      repairs = 1;
    mocks.get.mockImplementation((url: string) =>
      Promise.resolve({
        data:
          url === "/notifications/summary"
            ? { unreadCount: unread }
            : url === "/m3/todos/summary"
              ? { todoCount: repairs }
              : { pendingCount: pending },
      }),
    );
    const store = useNotifications();
    await store.refresh();
    expect(store.hasAttention).toBe(true);
    unread = 0;
    await store.refresh();
    expect(store.unreadCount).toBe(0);
    expect(store.pendingCount).toBe(1);
    expect(store.hasAttention).toBe(true);
    pending = 0;
    await store.refresh();
    expect(store.hasAttention).toBe(true);
    repairs = 0;
    await store.refresh();
    expect(store.hasAttention).toBe(false);
    unread = 1;
    await store.refresh();
    expect(store.pendingCount).toBe(0);
    expect(store.hasAttention).toBe(true);
  });
  it("preserves known attention and exposes refresh failure rather than reporting zero", async () => {
    mocks.get
      .mockResolvedValueOnce({ data: { unreadCount: 1 } })
      .mockResolvedValueOnce({ data: { pendingCount: 0 } })
      .mockResolvedValueOnce({ data: { todoCount: 0 } });
    const store = useNotifications();
    await store.refresh();
    mocks.get.mockRejectedValue(new Error("offline"));
    await store.refresh();
    expect(store.hasAttention).toBe(true);
    expect(store.error).toContain("暂不可用");
  });
  it("keeps the last known repair count when the M3 service is unavailable", async () => {
    mocks.get
      .mockResolvedValueOnce({ data: { unreadCount: 0 } })
      .mockResolvedValueOnce({ data: { pendingCount: 0 } })
      .mockResolvedValueOnce({ data: { todoCount: 2 } });
    const store = useNotifications();
    await store.refresh();
    expect(store.m3TodoCount).toBe(2);
    mocks.get
      .mockResolvedValueOnce({ data: { unreadCount: 0 } })
      .mockResolvedValueOnce({ data: { pendingCount: 0 } })
      .mockRejectedValueOnce(new Error("m3 offline"));
    await store.refresh();
    expect(store.m3TodoCount).toBe(2);
    expect(store.hasAttention).toBe(true);
    expect(store.error).toBe("");
  });
  it("discards responses from the previous session after reset", async () => {
    const resolves: ((value: unknown) => void)[] = [];
    mocks.get.mockImplementation(
      () => new Promise((resolve) => resolves.push(resolve)),
    );
    const store = useNotifications();
    const request = store.refresh();
    store.reset();
    mocks.identity.user = null;
    resolves[0]({ data: { unreadCount: 99 } });
    resolves[1]({ data: { pendingCount: 99 } });
    resolves[2]({ data: { todoCount: 99 } });
    await request;
    expect(store.unreadCount).toBe(0);
    expect(store.pendingCount).toBe(0);
    expect(store.m3TodoCount).toBe(0);
    expect(store.hasAttention).toBe(false);
    await store.refresh();
    expect(mocks.get).toHaveBeenCalledTimes(3);
  });
  it("skips both task APIs for a room operator and clears the last counts", async () => {
    const store = useNotifications();
    store.pendingCount = 2;
    store.m3TodoCount = 3;
    mocks.identity.user = { id: 3, permissions: ["workspace:read"] };
    mocks.get.mockResolvedValue({ data: { unreadCount: 0 } });
    await store.refresh();
    expect(mocks.get.mock.calls).toEqual([["/notifications/summary"]]);
    expect(store.pendingCount).toBe(0);
    expect(store.m3TodoCount).toBe(0);
    expect(store.hasAttention).toBe(false);
  });
  it("does not request approval tasks for a user without approval permission", async () => {
    mocks.identity.user = {
      id: 2,
      permissions: ["workspace:read", "m3:access"],
    };
    mocks.get.mockImplementation((url: string) =>
      Promise.resolve({
        data:
          url === "/notifications/summary"
            ? { unreadCount: 0 }
            : { todoCount: 0 },
      }),
    );
    const store = useNotifications();
    await store.refresh();
    expect(mocks.get).toHaveBeenCalledTimes(2);
    expect(mocks.get).toHaveBeenCalledWith("/notifications/summary");
    expect(mocks.get).toHaveBeenCalledWith("/m3/todos/summary");
    expect(store.pendingCount).toBe(0);
  });
});
