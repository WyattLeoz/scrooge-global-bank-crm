import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';
import { fileURLToPath, URL } from 'node:url';

// In gateway mode the dev server stands in for the BFF: browsers only ever call
// same-origin /api/v1 paths, and each prefix is routed to the owning service.
export default defineConfig(({ command, mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  // Mock mode signs anyone in as any seeded user, so deployable builds must explicitly select gateway mode.
  if (command === 'build' && env.VITE_API_MODE !== 'gateway' && env.VITE_ALLOW_MOCK_BUILD !== 'true') {
    throw new Error('Refusing to build without VITE_API_MODE=gateway. Set VITE_ALLOW_MOCK_BUILD=true only for a local demo build.');
  }
  const userManagement = env.USER_MANAGEMENT_URL ?? 'http://localhost:8081';
  const clientManagement = env.CLIENT_MANAGEMENT_URL ?? 'http://localhost:8082';
  const clientRequests = env.CLIENT_REQUEST_URL ?? 'http://localhost:8085';
  const accountManagement = env.ACCOUNT_MANAGEMENT_URL ?? 'http://localhost:8083';
  const documentAnalysis = env.DOCUMENT_ANALYSIS_URL ?? 'http://localhost:8080';
  const meetingCopilot = env.MEETING_COPILOT_URL ?? 'http://localhost:8084';

  return {
    plugins: [react(), tailwindcss()],
    resolve: { alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) } },
    server: {
      port: 5173,
      proxy: {
        '^/api/v1/clients/[^/]+/document-analyses': { target: documentAnalysis, changeOrigin: true },
        '^/api/v1/clients/[^/]+/accounts': { target: accountManagement, changeOrigin: true },
        '^/api/v1/accounts': { target: accountManagement, changeOrigin: true },
        '^/api/v1/clients': { target: clientManagement, changeOrigin: true },
        '^/api/v1/(cases|mailbox)': { target: clientRequests, changeOrigin: true },
        '^/api/v1/(users|me|audit-events|password-reset)': { target: userManagement, changeOrigin: true },
        '^/api/v1/(meetings|connectors)': { target: meetingCopilot, changeOrigin: true },
        '^/api/v1/documents': { target: meetingCopilot, changeOrigin: true },
      },
    },
  };
});
