import react from "@vitejs/plugin-react";
import { defineConfig, loadEnv } from "vite";

// https://vite.dev/config/
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), "VITE_");

  return {
    plugins: [react()],
    server: {
      proxy: {
        // 개발 중에는 같은 출처로 요청해야 httpOnly 쿠키가 그대로 오갑니다.
        "/api": {
          target: env.VITE_DEV_BASE_URL,
          changeOrigin: true,
        },
      },
    },
  };
});
