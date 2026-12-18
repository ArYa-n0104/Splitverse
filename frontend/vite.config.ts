import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// The production build lands in Spring Boot's static folder, so the app and the API share one origin
// (no CORS, SameSite cookies just work). In dev, Vite proxies /api to the Spring app on :8080.
export default defineConfig({
  plugins: [react()],
  build: {
    outDir: process.env.SPLITMINT_WEB_OUT ?? '../backend/src/main/resources/static',
    emptyOutDir: true,
    sourcemap: false,
  },
  server: {
    port: 5173,
    proxy: { '/api': 'http://localhost:8080', '/actuator': 'http://localhost:8080' },
  },
});
