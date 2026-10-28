import type { RouteRecordRaw } from "vue-router";

// Shared workspace route; staff operations remain authorized by M3 itself.
export const m3Routes: RouteRecordRaw[] = [
  {
    path: "m3",
    component: () => import("./pages/MaintenancePage.vue"),
    meta: {
      requiresAuth: true,
      permission: "workspace:read",
      title: "物业报修",
    },
  },
];
