import type { RouteRecordRaw } from "vue-router";
export const m2Routes: RouteRecordRaw[] = [
  {
    path: "m2/classrooms",
    component: () => import("./pages/ClassroomQueryPage.vue"),
    meta: { title: "教室查询", m2Permission: "m2:classroom:read" },
  },
  {
    path: "m2/apply",
    component: () => import("./pages/ClassroomApplicationPage.vue"),
    meta: { title: "整教室申请", m2Permission: "m2:application:self:read" },
  },
];
