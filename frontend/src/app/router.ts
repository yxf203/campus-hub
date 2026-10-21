import axios from "axios";
import { createRouter, createWebHistory } from "vue-router";
import { useIdentity } from "../features/identity/store";
import { safeDestination } from "./redirect";
import LoginPage from "../features/identity/LoginPage.vue";
import WorkspaceLayout from "../layouts/WorkspaceLayout.vue";
import StatusPage from "../shared/components/StatusPage.vue";
import ConnectionPage from "../shared/components/ConnectionPage.vue";
declare module "vue-router" {
  interface RouteMeta {
    requiresAuth?: boolean;
    permission?: string;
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
  return true;
});
window.addEventListener("session-expired", () => {
  // During initial restore the guard itself performs the redirect.
  const identity = useIdentity();
  const shouldRedirect =
    identity.ready && Boolean(router.currentRoute.value.meta.requiresAuth);
  identity.expire();
  if (shouldRedirect) void router.replace("/login");
});
