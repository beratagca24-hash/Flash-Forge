import { existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

import { defineConfig } from '@playwright/test';

/**
 * Browser tests against the real backend and a real PostgreSQL (TEST-007). Start the isolated stack first:
 * bash tests/e2e/stack.sh up (repository root). It writes the generated passwords to tests/e2e/.env.e2e.
 *
 * The "visual" project takes the screenshots for the visual assessment and checks nothing else, so it is not part
 * of `npm run test:e2e`; see package.json.
 */
const stackEnvironment = fileURLToPath(new URL('../tests/e2e/.env.e2e', import.meta.url));
if (existsSync(stackEnvironment)) {
  process.loadEnvFile(stackEnvironment);
}

const PORT = 4174;

export default defineConfig({
  outputDir: './test-results',
  forbidOnly: true,
  // A flaky test has to be fixed, not repeated until it passes.
  retries: 0,
  fullyParallel: true,
  workers: 4,
  timeout: 60_000,
  expect: { timeout: 10_000 },
  reporter: 'list',
  use: {
    baseURL: `http://localhost:${PORT}`,
    locale: 'tr-TR',
    timezoneId: 'Europe/Istanbul',
    // No traces and no HTML report: both would record typed passwords, cookies and CSRF tokens.
    trace: 'off',
    screenshot: 'only-on-failure',
  },
  projects: [
    { name: 'e2e', testDir: './e2e/tests', use: { browserName: 'chromium' } },
    { name: 'visual', testDir: './e2e/visual', use: { browserName: 'chromium' } },
  ],
  webServer: {
    // The production build, served with the same /api proxy as in development.
    command: `npm run build && npm run preview -- --port ${PORT} --strictPort`,
    url: `http://localhost:${PORT}`,
    reuseExistingServer: false,
    timeout: 120_000,
    env: { FLASHFORGE_API_TARGET: `http://127.0.0.1:${process.env.E2E_APP_PORT ?? '18081'}` },
  },
});
