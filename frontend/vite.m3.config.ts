import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";
import { createApiProxy } from "./vite.config";

// Opt-in entry: existing router, main, layout, proxy config and dependencies stay intact.
export default defineConfig({
  plugins: [
    vue(),
    {
      name: "m3-entry",
      transformIndexHtml: {
        order: "pre",
        handler(html) {
          return html.replace("/src/main.ts", "/src/features/m3/main.ts");
        },
      },
    },
  ],
  server: {
    host: "127.0.0.1",
    port: Number(process.env.M3_FRONTEND_PORT ?? 5173),
    strictPort: true,
    proxy: {
      "/api/v1/m3": process.env.M3_API_PROXY_TARGET ?? "http://127.0.0.1:8083",
      ...createApiProxy(),
    },
  },
  build: { outDir: "dist/m3" },
  preview: { host: "127.0.0.1", port: 4173, strictPort: true },
});
