import type { RouteRecordRaw } from "vue-router";
export const approvalRoutes: RouteRecordRaw[] = [
  {
    path: "m2/approval/tasks",
    component: () => import("./ApprovalListPage.vue"),
    meta: { title: "审批待办", permission: "m2:approval:read" },
  },
  {
    path: "m2/approval/tasks/:taskId",
    component: () => import("./ApprovalDetailPage.vue"),
    meta: { title: "审批处理", permission: "m2:approval:read" },
  },
  {
    path: "m2/approval/applications",
    component: () => import("./ApprovalListPage.vue"),
    meta: { title: "我的申请进度", permission: "workspace:read" },
  },
  {
    path: "m2/approval/applications/:applicationId",
    component: () => import("./ApprovalDetailPage.vue"),
    meta: { title: "申请进度", permission: "workspace:read" },
  },
];
