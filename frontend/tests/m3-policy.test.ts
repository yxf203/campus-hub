import { describe, expect, it } from "vitest";
import { actions, reportAttempt } from "../src/features/m3/policy";
import type { Access, WorkOrder } from "../src/features/m3/types";

const access: Access = {
  identity: { id: 1, username: "student", displayName: "合成学生" },
  scopes: [],
  canReport: true,
  capabilities: { acceptance: false, escalation: false, notifications: false },
};
const order = {
  id: "11111111-1111-4111-8111-111111111111",
  reporterId: 1,
  roomCode: "TEST-ROOM",
  assignedUsername: "tech",
  status: "REPORTED",
  repairSummary: null,
} as WorkOrder;

const dispatcherAccess: Access = {
  ...access,
  identity: { id: 2, username: "dispatcher", displayName: "合成派单人" },
  scopes: [{ role: "DISPATCHER", roomCode: "TEST-ROOM" }],
  capabilities: { acceptance: true, escalation: false, notifications: true },
};

describe("M3 actions", () => {
  it("lets a reporter cancel only before repair starts", () => {
    expect(actions(access, order).cancel).toBe(true);
    expect(
      actions(access, { ...order, status: "STARTING_REPAIR" }).cancel,
    ).toBe(false);
    expect(actions(access, { ...order, status: "IN_REPAIR" }).cancel).toBe(
      false,
    );
    expect(actions(access, { ...order, reporterId: 2 }).cancel).toBe(false);
  });
  it("requires dispatcher scope for this exact room", () => {
    const dispatcher = {
      ...access,
      scopes: [{ role: "DISPATCHER" as const, roomCode: "OTHER" }],
    };
    expect(actions(dispatcher, order).assign).toBe(false);
    dispatcher.scopes[0].roomCode = "TEST-ROOM";
    expect(actions(dispatcher, order).assign).toBe(true);
    expect(actions(dispatcher, { ...order, status: "IN_REPAIR" }).assign).toBe(
      false,
    );
  });
  it("requires the assigned technician and a repair record to submit", () => {
    const technician = {
      ...access,
      identity: { ...access.identity, username: "tech" },
      scopes: [{ role: "TECHNICIAN" as const, roomCode: "*" }],
    };
    expect(actions(technician, { ...order, status: "ASSIGNED" }).start).toBe(
      true,
    );
    expect(actions(technician, { ...order, status: "IN_REPAIR" }).submit).toBe(
      false,
    );
    expect(
      actions(technician, {
        ...order,
        status: "IN_REPAIR",
        repairSummary: "已测试",
      }).submit,
    ).toBe(true);
    expect(
      actions(technician, {
        ...order,
        assignedUsername: "someone-else",
        status: "ASSIGNED",
      }).start,
    ).toBe(false);
  });
  it("lets only the dispatching account accept a new order", () => {
    const waiting = {
      ...order,
      dispatcherId: 2,
      dispatcherUsername: "dispatcher",
      status: "WAITING_ACCEPTANCE" as const,
    };
    expect(actions(dispatcherAccess, waiting).accept).toBe(true);
    // The reporter, the assigned technician and another dispatcher cannot accept.
    expect(
      actions(
        {
          ...access,
          capabilities: { ...access.capabilities, acceptance: true },
        },
        waiting,
      ).accept,
    ).toBe(false);
    expect(
      actions(
        {
          ...dispatcherAccess,
          identity: { id: 3, username: "tech", displayName: "合成维修员" },
        },
        waiting,
      ).accept,
    ).toBe(false);
    expect(
      actions(dispatcherAccess, { ...waiting, status: "IN_REPAIR" }).accept,
    ).toBe(false);
  });
  it("keeps the historical reporter acceptance for orders without a dispatcher", () => {
    const reporter = {
      ...access,
      capabilities: { ...access.capabilities, acceptance: true },
    };
    const waiting = {
      ...order,
      dispatcherId: null,
      status: "WAITING_ACCEPTANCE" as const,
    };
    expect(actions(reporter, waiting).accept).toBe(true);
    expect(actions(dispatcherAccess, waiting).accept).toBe(false);
    expect(actions(reporter, { ...waiting, status: "IN_REPAIR" }).accept).toBe(
      false,
    );
  });
  it("offers the follow-up rating only to the dispatcher after a pass", () => {
    const passed = {
      ...order,
      dispatcherId: 2,
      status: "CLOSED" as const,
      acceptancePassed: true,
      rating: null,
    };
    expect(actions(dispatcherAccess, passed).rate).toBe(true);
    expect(actions(dispatcherAccess, { ...passed, rating: 4 }).rate).toBe(
      false,
    );
    expect(
      actions(dispatcherAccess, { ...passed, acceptancePassed: false }).rate,
    ).toBe(false);
    expect(
      actions({ ...dispatcherAccess, identity: { ...access.identity } }, passed)
        .rate,
    ).toBe(false);
    expect(actions(access, passed).rate).toBe(false);
  });
  it("reuses the submission key after a failed response, changing it only for changed content", () => {
    const input = {
      roomCode: "TEST",
      title: "灯具故障",
      description: "无法开启",
    };
    const first = reportAttempt(null, input);
    expect(reportAttempt(first, { ...input })).toBe(first);
    expect(reportAttempt(first, { ...input, title: "插座故障" }).key).not.toBe(
      first.key,
    );
  });
});
