import { describe, expect, it } from "vitest";
import { actions, reportAttempt } from "../src/features/m3/policy";
import type { Access, WorkOrder } from "../src/features/m3/types";

const access: Access = {
  identity: { id: 1, username: "student", displayName: "合成学生" },
  scopes: [],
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
  it("requires the reporter and server capability to accept a submitted repair", () => {
    const reporter = {
      ...access,
      capabilities: { ...access.capabilities, acceptance: true },
    };
    expect(
      actions(reporter, { ...order, status: "WAITING_ACCEPTANCE" }).accept,
    ).toBe(true);
    expect(
      actions(reporter, { ...order, status: "IN_REPAIR" }).accept,
    ).toBe(false);
    expect(
      actions(reporter, {
        ...order,
        reporterId: 2,
        status: "WAITING_ACCEPTANCE",
      }).accept,
    ).toBe(false);
    expect(
      actions(access, { ...order, status: "WAITING_ACCEPTANCE" }).accept,
    ).toBe(false);
  });
  it("reuses the submission key after a failed response, changing it only for changed content", () => {
    const input = {
      roomCode: "TEST",
      title: "灯具故障",
      description: "无法开启",
      priority: "NORMAL" as const,
    };
    const first = reportAttempt(null, input);
    expect(reportAttempt(first, { ...input })).toBe(first);
    expect(reportAttempt(first, { ...input, title: "插座故障" }).key).not.toBe(
      first.key,
    );
  });
});
