import axios from "axios";
import { createRouter, createWebHistory } from "vue-router";
import { useIdentity } from "../features/identity/store";
import { useM1Access } from "../features/m1/store";
import { m1Routes } from "../features/m1/routes";
import { m2Routes } from "../features/m2/routes";
import { approvalRoutes } from "../features/m2-approval/routes";
import { m3Routes } from "../features/m3/routes";
import { useM2Access } from "../features/m2/store";
import { safeDestination } from "./redirect";
import { hasAllPermissions } from "./authorization";
import LoginPage from "../features/identity/LoginPage.vue";
import WorkspaceLayout from "../layouts/WorkspaceLayout.vue";
import WorkspaceHomePage from "../features/m1/pages/WorkspaceHomePage.vue";
import StatusPage from "../shared/components/StatusPage.vue";
import ConnectionPage from "../shared/components/ConnectionPage.vue";
declare module "vue-router" {
  interface RouteMeta {
    requiresAuth?: boolean;
    permission?: string;
    m1Permission?: string;
    m2Permission?: string;
    m1Permissions?: string[];
    title?: string;
  }
}
export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: "/", redirect: "/app" },
    { path: "/login", component: LoginPage, meta: { title: "登录" } },
    {
      path: "/app",
      component: WorkspaceLayout,
      meta: {
        requiresAuth: true,
        permission: "workspace:read",
        title: "工作区",
      },
      children: [
        { path: "", component: WorkspaceHomePage },
        ...m1Routes,
        ...m2Routes,
        ...approvalRoutes,
        ...m3Routes,
        {
          path: "notifications",
          component: () =>
            import("../features/notifications/NotificationsPage.vue"),
          meta: { title: "我的通知" },
        },
      ],
    },
    {
      path: "/403",
      component: StatusPage,
      props: {
        code: "403",
        title: "暂无访问权限",
        message: "请联系项目管理员确认账号权限。",
      },
    },
    { path: "/connection-error", component: ConnectionPage },
    {
      path: "/:pathMatch(.*)*",
      component: StatusPage,
      props: {
        code: "404",
        title: "页面未找到",
        message: "请检查地址，或返回工作区。",
      },
    },
  ],
});
router.beforeEach(async (to) => {
  document.title = to.meta.title
    ? to.meta.title + " · 校园资源服务平台"
    : "校园资源服务平台";
  if (!to.meta.requiresAuth && to.path !== "/login") return true;
  const identity = useIdentity();
  try {
    await identity.restore();
  } catch (error) {
    if (axios.isAxiosError(error) && error.response?.status === 403)
      return "/403";
    return { path: "/connection-error" };
  }
  if (to.meta.requiresAuth && !identity.user)
    return { path: "/login", query: { redirect: safeDestination(to.path) } };
  if (to.path === "/login" && identity.user) return "/app";
  if (
    to.meta.permission &&
    !identity.user?.permissions.includes(to.meta.permission)
  )
    return "/403";
  const requiredM1Permissions =
    to.meta.m1Permissions ??
    (to.meta.m1Permission ? [to.meta.m1Permission] : []);
  if (requiredM1Permissions.length) {
    const m1 = useM1Access();
    try {
      await m1.restore();
    } catch (error) {
      if (axios.isAxiosError(error) && error.response?.status === 403)
        return "/403";
      return "/connection-error";
    }
    if (
      !m1.user ||
      !hasAllPermissions(m1.user.permissions, requiredM1Permissions)
    )
      return "/403";
  }
  if (to.meta.m2Permission) {
    const m2 = useM2Access();
    try {
      await m2.restore();
    } catch (error) {
      if (axios.isAxiosError(error) && error.response?.status === 403)
        return "/403";
      return "/connection-error";
    }
    if (!m2.permissions.includes(to.meta.m2Permission)) return "/403";
  }
  return true;
});
window.addEventListener("session-expired", () => {
  // During initial restore the guard itself performs the redirect.
  const identity = useIdentity();
  const m1 = useM1Access();
  const shouldRedirect =
    identity.ready && Boolean(router.currentRoute.value.meta.requiresAuth);
  identity.expire();
  m1.reset();
  useM2Access().reset();
  if (shouldRedirect) void router.replace("/login");
});
