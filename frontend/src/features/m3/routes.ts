import type { RouteRecordRaw } from "vue-router";
import MaintenancePage from "./pages/MaintenancePage.vue";

// Ready for the shared router's children array when its owner chooses to integrate M3.
export const m3Routes: RouteRecordRaw[] = [
  {
    path: "m3",
    component: MaintenancePage,
    meta: {
      requiresAuth: true,
      permission: "workspace:read",
      title: "物业报修",
    },
  },
];
