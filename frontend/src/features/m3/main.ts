import { router } from "../../app/router";
import WorkspaceLayout from "../../layouts/WorkspaceLayout.vue";
import { m3Routes } from "./routes";

router.addRoute({
  path: "/app/m3",
  component: WorkspaceLayout,
  meta: { requiresAuth: true, permission: "workspace:read", title: "物业报修" },
  children: m3Routes.map((route) => ({ ...route, path: "" })),
});

// The shared login intentionally restores only /app. This entry owns a fixed,
// authenticated return destination without broadening that shared allow-list.
let returnToMaintenance = ["/app/m3", "/login"].includes(
  window.location.pathname,
);
router.beforeEach((to) => {
  if (to.path === "/login") returnToMaintenance = true;
  if (to.path === "/app" && returnToMaintenance) {
    returnToMaintenance = false;
    return "/app/m3";
  }
  if (to.path === "/app/m3") returnToMaintenance = false;
  return true;
});

// Register before the shared bootstrap installs the router and starts navigation.
void import("../../main");
