import { defineConfig, devices } from '@playwright/test';

// Default: main's mock-backed desktop journeys.
// Built-app access checks: PLAYWRIGHT_STATIC_HOST=true npm run test:e2e
// Build dist/ first; the static host proxies APIs to the configured service URLs.
const staticHost = process.env.PLAYWRIGHT_STATIC_HOST === 'true';
const PORT = 4317;
const baseURL = process.env.WORKFLOW_SANDBOX_URL ?? `http://localhost:${PORT}`;

export default defineConfig({
  testDir: './e2e',
  fullyParallel: !staticHost,
  // Avoid overwhelming the local Vite server on machines with many logical CPUs.
  workers: process.env.CI ? undefined : 2,
  forbidOnly: Boolean(process.env.CI),
  retries: process.env.CI ? 2 : 0,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }]] : [['list']],
  use: {
    baseURL,
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: staticHost
    ? [
        {
          name: 'desktop',
          use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } },
          testMatch: /access\.spec\.ts/,
        },
      ]
    : [
        {
          name: 'desktop',
          use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } },
          testIgnore: /access\.spec\.ts/,
        },
      ],
  webServer: process.env.WORKFLOW_SANDBOX_URL
    ? undefined
    : staticHost
      ? {
          command: 'node scripts/static-host.mjs',
          url: `${baseURL}/runtime-config.json`,
          reuseExistingServer: false,
          timeout: 60_000,
          env: {
            PORT: String(PORT),
            CLIENT_MANAGEMENT_URL: process.env.CLIENT_MANAGEMENT_URL ?? 'http://localhost:8080',
            USER_MANAGEMENT_URL: process.env.USER_MANAGEMENT_URL ?? 'http://localhost:8081',
          },
        }
      : {
          command: `npx vite --port ${PORT} --strictPort`,
          url: baseURL,
          env: { VITE_API_MODE: 'mock' },
          reuseExistingServer: false,
          timeout: 60_000,
        },
});
