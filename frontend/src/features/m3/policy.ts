import type { Access, ReportInput, WorkOrder } from "./types";

export const statusText = {
  REPORTED: "已上报 · 待定级",
  ASSIGNED: "已派单",
  STARTING_REPAIR: "下架处理中",
  IN_REPAIR: "维修中",
  WAITING_ACCEPTANCE: "待派单人验收",
  RESTORING: "恢复处理中",
  CLOSED: "已完成",
  CANCELLED: "已撤销",
} as const;

export function orderStatus(order: WorkOrder) {
  return order.status === "WAITING_ACCEPTANCE" && order.dispatcherId == null
    ? "待报修人验收"
    : statusText[order.status];
}

export function actions(access: Access, order: WorkOrder) {
  const scoped = (roles: string[]) =>
    access.scopes.some(
      (scope) =>
        roles.includes(scope.role) &&
        ["*", order.roomCode].includes(scope.roomCode),
    );
  const dispatch = scoped(["DISPATCHER", "MANAGER", "TECHNICIAN"]);
  const assigned = order.assignedUsername === access.identity.username;
  const repair =
    order.assignmentType === "EXTERNAL"
      ? assigned && scoped(["MANAGER"])
      : scoped(["MANAGER"]) || (assigned && scoped(["TECHNICIAN"]));
  // New orders are accepted by the dispatcher of the latest successful assignment; orders without
  // a recorded dispatcher keep the historical reporter acceptance.
  const dispatcher = order.dispatcherId === access.identity.id;
  const acceptor =
    order.dispatcherId == null
      ? order.reporterId === access.identity.id
      : dispatcher;
  return {
    cancel:
      order.reporterId === access.identity.id &&
      ["REPORTED", "ASSIGNED"].includes(order.status),
    assign: dispatch && ["REPORTED", "ASSIGNED"].includes(order.status),
    start: repair && order.status === "ASSIGNED",
    note: repair && order.status === "IN_REPAIR",
    submit:
      repair && order.status === "IN_REPAIR" && Boolean(order.repairSummary),
    retry:
      (dispatch || repair) &&
      ["STARTING_REPAIR", "RESTORING"].includes(order.status),
    accept:
      access.capabilities.acceptance &&
      acceptor &&
      order.status === "WAITING_ACCEPTANCE",
    rate:
      access.capabilities.acceptance &&
      dispatcher &&
      order.acceptancePassed &&
      order.rating == null,
  };
}

export interface ReportAttempt {
  key: string;
  fingerprint: string;
}
export function reportAttempt(
  previous: ReportAttempt | null,
  input: ReportInput,
): ReportAttempt {
  const fingerprint = JSON.stringify(input);
  return previous?.fingerprint === fingerprint
    ? previous
    : { key: crypto.randomUUID(), fingerprint };
}
