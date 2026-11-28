/// <reference types="vitest/config" />
import react from '@vitejs/plugin-react';
import { defineConfig, loadEnv } from 'vite';

// Same origin as production: Caddy serves this app and proxies /v1/* to platform-api, so in development
// the Vite server proxies /v1 too. The review session cookie (SameSite=Strict) then works without CORS.
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, '.', '');
  const target = env.REVIEW_API_TARGET || 'http://127.0.0.1:18080';
  return {
    plugins: [react()],
    base: env.REVIEW_BASE_PATH || '/',
    server: {
      port: 5180,
      strictPort: true,
      proxy: { '/v1': { target, changeOrigin: false } },
    },
    preview: { port: 5181, proxy: { '/v1': { target, changeOrigin: false } } },
    test: {
      environment: 'jsdom',
      setupFiles: ['./src/test/setup.ts'],
      css: false,
      restoreMocks: true,
    },
  };
});
