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
  {
    // Public-inbox deep link: the page re-checks the current identity and room scope on load.
    path: "m3/orders/:id",
    component: () => import("./pages/MaintenancePage.vue"),
    meta: {
      requiresAuth: true,
      permission: "workspace:read",
      title: "物业报修",
    },
  },
];
