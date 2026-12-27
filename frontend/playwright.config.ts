import { existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

import { defineConfig } from '@playwright/test';

/**
 * Browser tests against the real backend and a real PostgreSQL (TEST-007). Start the isolated stack first:
 * bash tests/e2e/stack.sh up (repository root). It writes the generated passwords to tests/e2e/.env.e2e.
 * E2E_STACK=<name> selects another stack; with its own E2E_WEB_PORT it can be tested at the same time.
 *
 * The "visual" project takes the screenshots for the visual assessment and checks nothing else, so it is not part
 * of `npm run test:e2e`; see package.json.
 */
const STACK = process.env.E2E_STACK ?? 'e2e';
const stackEnvironment = fileURLToPath(new URL(`../tests/e2e/.env.${STACK}`, import.meta.url));
if (existsSync(stackEnvironment)) {
  process.loadEnvFile(stackEnvironment);
}

const PORT = Number(process.env.E2E_WEB_PORT ?? '4174');
const BUILD = `dist/${STACK}`;
const PAYMENT_TESTS = /payments\.spec\.ts$/;

export default defineConfig({
  outputDir: `./test-results/${STACK}`,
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
    {
      name: 'e2e',
      testDir: './e2e/tests',
      testIgnore: PAYMENT_TESTS,
      use: { browserName: 'chromium' },
      // Runs after the project, also when a test of it has failed, and with every `--project=e2e`.
      teardown: 'e2e-payments',
    },
    // How payments are decided is one setting for the whole backend: one test at a time, and nothing beside it.
    {
      name: 'e2e-payments',
      testDir: './e2e/tests',
      testMatch: PAYMENT_TESTS,
      workers: 1,
      use: { browserName: 'chromium' },
    },
    // One worker: each catalogue sets up the campaigns of the whole stack for itself.
    { name: 'visual', testDir: './e2e/visual', workers: 1, use: { browserName: 'chromium' } },
  ],
  webServer: {
    // The production build, served with the same /api proxy as in development.
    // Vite allows one preview process per project by default. Here each stack has its own port and build folder, and
    // --strictPort still refuses a port in use.
    command:
      `npm run build -- --outDir ${BUILD} && ` +
      `npm run preview -- --outDir ${BUILD} --port ${PORT} --strictPort --bypass-lock`,
    url: `http://localhost:${PORT}`,
    reuseExistingServer: false,
    timeout: 120_000,
    env: { FLASHFORGE_API_TARGET: `http://127.0.0.1:${process.env.E2E_APP_PORT ?? '18081'}` },
  },
});
