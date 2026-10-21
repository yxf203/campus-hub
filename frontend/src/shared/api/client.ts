import axios from "axios";
export const api = axios.create({
  baseURL: "/api/v1",
  timeout: 10000,
  withCredentials: true,
});
let csrf: { token: string; headerName: string } | null = null;
export async function refreshCsrf() {
  csrf = (await api.get<{ token: string; headerName: string }>("/auth/csrf"))
    .data;
  return csrf!;
}
export function clearCsrf() {
  csrf = null;
}
api.interceptors.request.use(async (config) => {
  if (!["get", "head", "options"].includes(config.method ?? "get")) {
    const token = csrf ?? (await refreshCsrf());
    config.headers.set(token.headerName, token.token);
  }
  return config;
});
api.interceptors.response.use(undefined, (error) => {
  if (error.response?.status === 401 && error.config?.url !== "/auth/login") {
    window.dispatchEvent(new Event("session-expired"));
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
