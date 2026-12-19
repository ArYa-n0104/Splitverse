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
    // The tour's captions file must stay a real file: the CSP doesn't allow a data: address for media.
    assetsInlineLimit: (file) => (file.endsWith('.vtt') ? false : undefined),
  },
  // The tour video and its captions get a content hash in their names, like scripts and styles,
  // so a new version always reaches people instead of an old copy from a cache.
  assetsInclude: ['**/*.vtt'],
  server: {
    port: 5173,
    proxy: { '/api': 'http://localhost:8080', '/actuator': 'http://localhost:8080' },
  },
});
