import { fileURLToPath } from 'node:url';
import { defineConfig, devices } from '@playwright/test';

// Isolated component checks with mocked API responses. These do not prove real sign-in or backend integration.
export default defineConfig({
  testDir: '.',
  testMatch: '*.spec.ts',
  fullyParallel: true,
  // Avoid overwhelming the local Vite server on machines with many logical CPUs.
  workers: process.env.CI ? undefined : 2,
  forbidOnly: Boolean(process.env.CI),
  use: { baseURL: 'http://127.0.0.1:4318', ...devices['Desktop Chrome'], trace: 'retain-on-failure' },
  webServer: {
    command: 'npm run dev -- --host 127.0.0.1 --port 4318 --strictPort',
    // These tests stub the real API and Cognito, so the app must run against them, not the built-in mock.
    env: { VITE_API_MODE: 'gateway' },
    cwd: fileURLToPath(new URL('../../', import.meta.url)),
    url: 'http://127.0.0.1:4318/tests/browser/verification-review.html',
    reuseExistingServer: false,
  },
});
