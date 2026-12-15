import axios from "axios";
export const api = axios.create({
  baseURL: "/api/v1",
  timeout: 10000,
  withCredentials: true,
});
type CsrfToken = { token: string; headerName: string };
let identityCsrf: CsrfToken | null = null;
let m1Csrf: CsrfToken | null = null;
export async function refreshCsrf(scope: "identity" | "m1" = "identity") {
  const token = (
    await api.get<CsrfToken>(scope === "m1" ? "/m1/csrf" : "/auth/csrf")
  ).data;
  if (scope === "m1") m1Csrf = token;
  else identityCsrf = token;
  return token;
}
export function clearCsrf() {
  identityCsrf = null;
  m1Csrf = null;
}
api.interceptors.request.use(async (config) => {
  if (!["get", "head", "options"].includes(config.method ?? "get")) {
    const scope = config.url?.startsWith("/m1/") ? "m1" : "identity";
    const token =
      (scope === "m1" ? m1Csrf : identityCsrf) ?? (await refreshCsrf(scope));
    config.headers.set(token.headerName, token.token);
  }
  return config;
});
api.interceptors.response.use(undefined, async (error) => {
  const url = error.config?.url ?? "";
  // M1 has a separate session validation boundary. Confirm the central session
  // before expiring it, because an M1 service can reject a session it does not
  // know while the identity service still considers the workspace session valid.
  if (error.response?.status === 401 && url.startsWith("/m1/")) {
    try {
      await api.get("/auth/me");
    } catch {
      // The /auth/me interceptor emits session-expired for a central 401.
      // Preserve the original M1 error for the caller in either case.
    }
  }
  if (
    error.response?.status === 401 &&
    url !== "/auth/login" &&
    !url.startsWith("/m1/")
  ) {
    window.dispatchEvent(new Event("session-expired"));
  }
  // The M1 CSRF token is bound to the session and expires after 15 minutes; a
  // stale token surfaces as 403 CSRF_INVALID. Refresh it once and retry the write.
  const config = error.config;
  if (
    config &&
    !config.__csrfRetried &&
    error.response?.status === 403 &&
    error.response?.data?.code === "CSRF_INVALID"
  ) {
    config.__csrfRetried = true;
    m1Csrf = null;
    return api(config);
  }
  return Promise.reject(error);
});
export function errorMessage(
  error: unknown,
  fallback = "暂时无法连接服务，请稍后重试",
) {
  return axios.isAxiosError(error)
    ? (error.response?.data?.message ?? fallback)
    : fallback;
}
