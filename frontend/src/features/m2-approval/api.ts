import { api } from "../../shared/api/client";
export interface ApprovalItem {
  task_id?: string;
  application_id: string;
  application_no: string;
  applicant_name_snapshot: string;
  room_name_snapshot: string;
  room_code: string;
  building_code?: string | null;
  building_name?: string | null;
  starts_at: string;
  ends_at: string;
  submitted_at: string;
  activity_name: string;
  purpose: string;
  expected_attendees: number;
  remarks: string;
  approval_status: string | null;
  current_level: number | null;
  task_status?: string;
  task_level?: number;
  task_deadline?: string;
  last_error?: string;
  can_withdraw?: boolean;
  flow_configured?: boolean;
  closure_reason?: string | null;
  closed_at?: string | null;
  deadline_at?: string;
  resource_state?: string;
  termination_kind?: string | null;
}
export interface ApprovalDetail {
  application: ApprovalItem;
  steps: {
    id: string;
    level: number;
    status: string;
    approver_name: string;
    deadline_at: string;
    resolved_at?: string | null;
  }[];
  history: {
    action: string;
    comment: string;
    created_at: string;
    actor_name: string | null;
    level: number | null;
  }[];
}
export interface ApprovalPage {
  items: ApprovalItem[];
  total: number;
  pendingCount?: number;
}
export const labels: Record<string, string> = {
  WAITING: "等待上一级",
  PENDING: "待处理",
  PENDING_REVIEW: "待审批",
  APPROVED: "已通过",
  REJECTED: "已驳回",
  CANCELLED: "已终止",
  WITHDRAWN: "已撤回",
  EXPIRED: "已超时",
  CONFIRMING: "等待资源确认",
  RESOURCE_CONFLICT: "教室占用冲突",
  CANCELLING: "正在释放占用",
  SUBMITTED: "进入审批",
  APPLICATION_SUBMITTED: "提交申请",
  RESOURCE_CONFIRMED: "整室占用已确认",
  RESOURCE_RELEASED: "整室占用已释放",
};
export function label(status?: string | null) {
  return status ? (labels[status] ?? status) : "等待配置审批流程";
}
/** Keep the text alongside color; unknown/terminal neutral states stay grey. */
export function statusTone(
  status?: string | null,
): "success" | "warning" | "danger" | "info" {
  if (["APPROVED", "CONFIRMED", "RESOURCE_CONFIRMED"].includes(status ?? ""))
    return "success";
  if (["REJECTED", "RESOURCE_CONFLICT", "CONFLICT"].includes(status ?? ""))
    return "danger";
  if (
    [
      "PENDING",
      "PENDING_REVIEW",
      "CONFIRMING",
      "CANCELLING",
      "UNKNOWN",
      "RELEASE_PENDING",
    ].includes(status ?? "")
  )
    return "warning";
  return "info";
}
export function actionLabel(action: string) {
  return action === "WITHDRAWN" ? "提交撤回申请" : label(action);
}
export function progress(
  status: string | null,
  level: number | null,
  termination?: string | null,
) {
  if (status === "CONFIRMING") return "审批已完成 · 等待资源确认";
  if (status === "APPROVED") return "审批已完成 · 整室占用已生效";
  if (status === "RESOURCE_CONFLICT") return "审批已完成 · 教室占用冲突";
  if (status === "CANCELLING")
    return termination === "WITHDRAWN"
      ? "正在撤回 · 等待资源释放"
      : "正在释放占用";
  if (status === "PENDING_REVIEW")
    return level ? `第 ${level} 级 · 待审批` : "待审批 · 等待配置审批流程";
  return label(status);
}
export const approvalPageSize = 20;
export function roomLabel(item: ApprovalItem) {
  const name = item.room_name_snapshot.trim();
  const code = item.room_code;
  const room =
    !name || name === code
      ? code
      : name.includes(code)
        ? name
        : `${code}（${name}）`;
  return item.building_name && !room.includes(item.building_name)
    ? `${item.building_name} · ${room}`
    : room;
}
export function time(value?: string) {
  return value
    ? new Date(value).toLocaleString("zh-CN", { timeZone: "Asia/Shanghai" })
    : "—";
}
export async function getTasks(status: string, page: number) {
  return (
    await api.get<ApprovalPage>("/m2/approval/tasks", {
      params: { status, page, pageSize: approvalPageSize },
    })
  ).data;
}
export interface OwnFilters {
  roomKeyword?: string;
  status?: string;
  submittedFrom?: string;
  submittedTo?: string;
}
export async function getOwn(page: number, filters: OwnFilters = {}) {
  return (
    await api.get<ApprovalPage>("/m2/approval/applications", {
      params: { page, pageSize: approvalPageSize, ...filters },
    })
  ).data;
}
export async function withdrawApplication(id: string, requestId: string) {
  return (
    await api.post<ApprovalDetail>(`/m2/approval/applications/${id}/withdraw`, {
      requestId,
      reason: "申请人主动撤回",
    })
  ).data;
}
