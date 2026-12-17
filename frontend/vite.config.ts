import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// `npm run build` writes straight into Spring Boot's static folder, so the
// backend jar serves the UI from the same origin as the API.
export default defineConfig({
  plugins: [react()],
  build: {
    outDir: "../src/main/resources/static",
    emptyOutDir: true,
  },
  server: {
    port: 5173,
    proxy: {
      "/api": "http://localhost:8080",
    },
  },
});
