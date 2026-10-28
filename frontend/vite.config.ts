import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";

export function createApiProxy(
  env: Record<string, string | undefined> = process.env,
) {
  return {
    "/api/v1/m3": env.M3_API_PROXY_TARGET ?? "http://127.0.0.1:8083",
    "/api/v1/m1": env.M1_API_PROXY_TARGET ?? "http://127.0.0.1:8081",
    "/api": env.IDENTITY_API_PROXY_TARGET ?? "http://127.0.0.1:8080",
  };
}

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      ...createApiProxy(),
    },
  },
  preview: { host: "127.0.0.1", port: 4173, strictPort: true },
});
