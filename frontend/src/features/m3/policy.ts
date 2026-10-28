import type { Access, ReportInput, WorkOrder } from "./types";

export const statusText = {
  REPORTED: "待派单",
  ASSIGNED: "已派单",
  STARTING_REPAIR: "下架处理中",
  IN_REPAIR: "维修中",
  WAITING_ACCEPTANCE: "待验收",
  RESTORING: "恢复处理中",
  CLOSED: "已完成",
  CANCELLED: "已撤销",
} as const;

export function actions(access: Access, order: WorkOrder) {
  const scoped = (roles: string[]) =>
    access.scopes.some(
      (scope) =>
        roles.includes(scope.role) &&
        ["*", order.roomCode].includes(scope.roomCode),
    );
  const dispatch = scoped(["DISPATCHER", "MANAGER"]);
  const repair =
    order.assignedUsername === access.identity.username &&
    scoped(["TECHNICIAN"]);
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
      order.reporterId === access.identity.id &&
      order.status === "WAITING_ACCEPTANCE",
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
