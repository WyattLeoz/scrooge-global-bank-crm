// Local-only Vite launcher. No browser-test driver, credential file or shared AWS service.
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { request } from 'node:http';

const root = fileURLToPath(new URL('../../../frontend/', import.meta.url));
const require = createRequire(`${root}/package.json`);
const { createServer } = await import(require.resolve('vite'));
const { WORKFLOW_DEMO_BACKEND: backend, WORKFLOW_DEMO_TOKEN: token, WORKFLOW_DEMO_CAMPAIGN: campaign } = process.env;
if (!backend || !token || !campaign || new URL(backend).hostname !== '127.0.0.1') {
  throw new Error('Launch with dev/workflow-demo.sh; only a loopback backend is supported.');
}

const model = process.env.WORKFLOW_DEMO_MODEL;
if (!['fake', 'disabled', 'bedrock'].includes(model)) throw new Error('Unknown backend model mode.');
const generationLabel = model === 'bedrock' ? 'Real Bedrock generation' : model === 'fake' ? 'Local fake AI' : 'AI disabled';
const modelDetails = model === 'bedrock' ? `Model: ${process.env.WORKFLOW_DEMO_MODEL_ID} · Region: ${process.env.WORKFLOW_DEMO_REGION}` : '';

const bootstrap = `
import { setTransport } from '/src/api/http.ts';
import { mockTransport, mockUsers, mockOpenSession } from '/src/mock/server.ts';
import { workflowDemoCatalogPath, workflowDemoCampaign } from '/src/mock/outreach/workflowDemo.ts';
const maya = mockUsers().find(user => user.email === 'maya.lim@precisionledger.sg');
sessionStorage.setItem('precision-ledger-tokens', JSON.stringify({
  accessToken: mockOpenSession(maya.id), expiresAt: Date.now() + 8 * 3600000
}));
setTransport(async req => {
  if (req.path.split('?')[0] === workflowDemoCatalogPath) {
    return { status: 200, headers: {}, body: [workflowDemoCampaign(${JSON.stringify(campaign)})] };
  }
  const path = req.path.split('?')[0];
  if (path !== '/api/v1/outreach/workflows' && !path.startsWith('/api/v1/outreach/workflows/')) return mockTransport(req);
  const response = await fetch(req.path, {
    method: req.method, headers: { 'Content-Type': 'application/json' },
    body: req.body === undefined ? undefined : JSON.stringify(req.body), signal: req.signal
  });
  return { status: response.status, headers: Object.fromEntries(response.headers), body: await response.json() };
});
await import('/src/main.tsx');
`;
const server = await createServer({
  root, mode: 'development',
  define: { 'import.meta.env.VITE_API_MODE': JSON.stringify('mock'), 'import.meta.env.VITE_WORKFLOW_LOCAL_DEMO': 'true', 'import.meta.env.VITE_WORKFLOW_GENERATION_LABEL': JSON.stringify(generationLabel), 'import.meta.env.VITE_WORKFLOW_MODEL_DETAILS': JSON.stringify(modelDetails) },
  server: { host: '127.0.0.1', port: 4317, strictPort: true, open: false },
  plugins: [{
    name: 'outreach-local-sandbox',
    transformIndexHtml(html) { return html.replace('/src/main.tsx', '/workflow-demo-bootstrap.js'); },
    configureServer(vite) {
      vite.middlewares.use((req, res, next) => {
        if (req.url?.split('?')[0] === '/workflow-demo-bootstrap.js') {
          res.setHeader('Content-Type', 'text/javascript');
          res.end(bootstrap);
          return;
        }
        if (!/^\/api\/v1\/outreach\/workflows(?:\/|\?|$)/.test(req.url ?? '')) return next();
        const upstream = request(new URL(req.url, backend), {
          method: req.method,
          headers: { 'Content-Type': 'application/json', Authorization: token },
        }, response => {
          res.writeHead(response.statusCode, { 'Content-Type': response.headers['content-type'] ?? 'application/json' });
          response.pipe(res);
        });
        upstream.on('error', () => {
          res.writeHead(502, { 'Content-Type': 'application/json' });
          res.end(JSON.stringify({ title: 'Local Outreach backend is unavailable.' }));
        });
        req.pipe(upstream);
      });
    },
  }],
});
await server.listen();
console.log('\nWORKFLOW SANDBOX READY: http://127.0.0.1:4317/app/outreach/workflows');
console.log(`Refresh and reopen freely. Synthetic clients · ${generationLabel} · local captured email only.`);
console.log('Keep this terminal running. Ctrl+C stops this sandbox and its disposable database.\n');
for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, async () => { await server.close(); process.exit(0); });
