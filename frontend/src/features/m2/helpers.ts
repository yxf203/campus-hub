export const reasonLabels: Record<string, string> = {
  ROOM_INACTIVE: "教室已停用",
  POLICY_UNCONFIGURED: "尚未配置整教室申请规则",
  POLICY_DISABLED: "暂未开放整教室申请",
  CAPACITY_EXCEEDED: "人数超过申请上限",
  OUTSIDE_OPENING_HOURS: "不在完整开放时段内",
  PERSONAL_BOOKING_CONFLICT: "存在个人座位预约",
  ROOM_OCCUPANCY_CONFLICT: "存在整教室占用",
  MAINTENANCE_CONFLICT: "存在维修占用",
  PENDING_APPLICATION: "有其他整教室申请待审批，仍可申请",
  PAST_TIME: "该时段已过去",
  CROSS_DAY_WINDOW: "当前不支持跨日申请",
};
export const statusLabels: Record<string, string> = {
  PENDING_REVIEW: "待审批",
  CONFIRMING: "资源确认中",
  APPROVED: "已批准",
  REJECTED: "已驳回",
  WITHDRAWN: "已撤回",
  EXPIRED: "已过期",
};
export const resourceLabels: Record<string, string> = {
  NOT_REQUESTED: "未占用教室",
  PENDING: "确认中",
  UNKNOWN: "确认结果待核实",
  CONFIRMED: "占用已确认",
  CONFLICT: "资源冲突",
  RELEASE_PENDING: "释放中",
  RELEASED: "已释放",
};
export function defaultDate(now = new Date()) {
  const today = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Shanghai",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(now);
  const [year, month, day] = today.split("-").map(Number);
  return new Date(Date.UTC(year, month - 1, day + 1))
    .toISOString()
    .slice(0, 10);
}
export function campusTime(date: string, hour: number) {
  return date + "T" + String(hour).padStart(2, "0") + ":00:00+08:00";
}
export function windowError(
  date: string,
  start: number,
  end: number,
  now = Date.now(),
) {
  if (
    !/^\d{4}-\d{2}-\d{2}$/.test(date) ||
    !Number.isInteger(start) ||
    !Number.isInteger(end) ||
    start < 0 ||
    end > 23 ||
    end - start < 1 ||
    end - start > 4
  )
    return "请选择同一天的整点时段，持续 1–4 小时。";
  const ms = Date.parse(campusTime(date, start));
  if (!Number.isFinite(ms) || ms <= now)
    return "开始时间必须晚于当前时间（北京时间）。";
  return "";
}
export function displayTime(value: string) {
  return new Intl.DateTimeFormat("zh-CN", {
    timeZone: "Asia/Shanghai",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  }).format(new Date(value));
}
export function isUuid(value: unknown): value is string {
  return (
    typeof value === "string" &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(
      value,
    )
  );
}
