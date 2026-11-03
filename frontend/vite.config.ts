import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';
import { fileURLToPath, URL } from 'node:url';
import { CLIENT_MANAGEMENT_PATH_PREFIXES, USER_MANAGEMENT_PATH_PREFIXES } from './scripts/service-routing.mjs';

// In gateway mode the dev server stands in for the BFF: browsers only ever call
// same-origin /api/v1 paths, and each prefix is routed to the owning service.
export default defineConfig(({ command, mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  // Mock mode signs anyone in as any seeded user, so deployable builds must explicitly select gateway mode.
  if (command === 'build' && env.VITE_API_MODE !== 'gateway' && env.VITE_ALLOW_MOCK_BUILD !== 'true') {
    throw new Error('Refusing to build without VITE_API_MODE=gateway. Set VITE_ALLOW_MOCK_BUILD=true only for a local demo build.');
  }
  const outreach = env.OUTREACH_MANAGEMENT_URL ?? 'http://localhost:8086';
  const userManagement = env.USER_MANAGEMENT_URL ?? 'http://localhost:8081';
  const clientManagement = env.CLIENT_MANAGEMENT_URL ?? 'http://localhost:8082';
  const clientRequests = env.CLIENT_REQUEST_URL ?? 'http://localhost:8085';
  // Accounts now belong to Client Management; retain an explicit override for other environments.
  const accountManagement = env.ACCOUNT_MANAGEMENT_URL || clientManagement;
  const lakeAgent = env.LAKE_AGENT_URL ?? 'http://localhost:8090';

  // Vite matches the full request URL, so a query string is also a valid prefix boundary.
  // Specific main service routes must precede the consolidated Client Management fallback.
  const proxy: Record<string, { target: string; changeOrigin: true }> = {
    '^/api/v1/outreach(?:/|[?]|$)': { target: outreach, changeOrigin: true },
    '^/api/v1/follow-ups(?:/|[?]|$)': { target: outreach, changeOrigin: true },
    '^/api/v1/clients/[^/]+/accounts(?:/|[?]|$)': { target: accountManagement, changeOrigin: true },
    '^/api/v1/accounts(?:/|[?]|$)': { target: accountManagement, changeOrigin: true },
    '^/api/v1/(cases|mailbox)(?:/|[?]|$)': { target: clientRequests, changeOrigin: true },
    '^/api/v1/lake(?:/|[?]|$)': { target: lakeAgent, changeOrigin: true },
    '^/api/v1/password-reset(?:/|[?]|$)': { target: userManagement, changeOrigin: true },
  };
  for (const prefix of USER_MANAGEMENT_PATH_PREFIXES) {
    proxy[`^${prefix}(?:/|[?]|$)`] = { target: userManagement, changeOrigin: true };
  }
  for (const prefix of CLIENT_MANAGEMENT_PATH_PREFIXES) {
    const context = `^${prefix}(?:/|[?]|$)`;
    // Preserve the explicit account override above; the remaining paths include transactions and /actuator.
    if (!(context in proxy)) proxy[context] = { target: clientManagement, changeOrigin: true };
  }

  return {
    plugins: [react(), tailwindcss()],
    resolve: { alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) } },
    // Browser tests fake every response they check and run no services: a request they leave unfaked gets a plain 404
    // from Vite instead of a connection error logged for each attempt to reach a service that is not there.
    server: { port: 5173, proxy: env.CRM_DEV_PROXY === 'off' ? {} : proxy },
  };
});
