import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

// The browser only talks to the Vite origin, so session and CSRF cookies stay same-origin and no
// CORS configuration is needed (ADR-012). changeOrigin stays off: the backend then sees the Host
// the browser used, as it would behind the production reverse proxy. FLASHFORGE_API_TARGET points the
// browser tests at their own backend (playwright.config.ts).
const proxy = {
  '/api': { target: process.env.FLASHFORGE_API_TARGET ?? 'http://localhost:8080' },
};

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: { proxy },
  preview: { proxy },
  test: {
    environment: 'jsdom',
    // By default Vitest empties CSS modules; theme.test.ts needs the text of the stylesheets.
    css: { include: [/\.css\?raw/] },
    include: ['src/**/*.test.{ts,tsx}', 'tests/**/*.test.{ts,tsx}'],
    setupFiles: ['./tests/setup.ts'],
  },
});
