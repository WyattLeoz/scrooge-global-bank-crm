import assert from 'node:assert/strict';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { loadConfigFromFile } from 'vite';

const configFile = fileURLToPath(new URL('../vite.config.ts', import.meta.url));
const frontend = fileURLToPath(new URL('../', import.meta.url));
const defaults = {
  USER_MANAGEMENT_URL: 'http://user.test:8081',
  CLIENT_MANAGEMENT_URL: 'http://client.test:8082',
  ACCOUNT_MANAGEMENT_URL: '',
  CLIENT_REQUEST_URL: 'http://cases.test:8085',
  DOCUMENT_ANALYSIS_URL: 'http://documents.test:8080',
  MEETING_COPILOT_URL: 'http://copilot.test:8084',
  LAKE_AGENT_URL: 'http://lake.test:8090',
  VITE_API_MODE: 'gateway',
  VITE_ALLOW_MOCK_BUILD: 'false',
};

async function configWith(overrides, command, check) {
  const env = { ...defaults, ...overrides };
  const previous = Object.fromEntries(Object.keys(env).map((key) => [key, process.env[key]]));
  Object.assign(process.env, env);
  try {
    const result = await loadConfigFromFile({ command, mode: 'test' }, configFile, frontend, 'silent');
    assert.ok(result);
    await check(result.config);
  } finally {
    for (const [key, value] of Object.entries(previous)) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
  }
}

function destination(config, pathname) {
  const entry = Object.entries(config.server.proxy).find(([pattern]) => new RegExp(pattern).test(pathname));
  assert.ok(entry, `No proxy for ${pathname}`);
  return entry[1].target;
}

test('Vite preserves main service routes ahead of consolidated client/account/transaction routes', async () => {
  await configWith({}, 'serve', (config) => {
    const groups = [
      [
        defaults.USER_MANAGEMENT_URL,
        [
          '/api/v1/me',
          '/api/v1/users/1',
          '/api/v1/audit-events',
          '/api/v1/password-reset',
          '/api/v1/password-reset-requests',
          '/api/v1/password-reset-completions',
        ],
      ],
      [
        defaults.CLIENT_MANAGEMENT_URL,
        [
          '/api/v1/clients/1',
          '/api/v1/clients/1/accounts',
          '/api/v1/accounts/1',
          '/api/v1/accounts/1/transactions',
          '/api/v1/transactions/1',
          '/actuator/health',
          '/api/v1/unknown',
          '/api/v1/medicals',
          '/api/v1/users-export',
        ],
      ],
      [defaults.CLIENT_REQUEST_URL, ['/api/v1/cases', '/api/v1/mailbox']],
      [defaults.MEETING_COPILOT_URL, ['/api/v1/meetings', '/api/v1/connectors', '/api/v1/documents/1']],
      [defaults.DOCUMENT_ANALYSIS_URL, ['/api/v1/clients/1/document-analyses/2']],
      [defaults.LAKE_AGENT_URL, ['/api/v1/lake/ask', '/api/v1/lake/suggest']],
    ];
    for (const [target, paths] of groups) {
      for (const path of paths) assert.equal(destination(config, path), target, path);
    }
  });
});

test('an explicit account destination overrides only account routes', async () => {
  await configWith({ ACCOUNT_MANAGEMENT_URL: 'http://account.test:8083' }, 'serve', (config) => {
    assert.equal(destination(config, '/api/v1/accounts/1'), 'http://account.test:8083');
    assert.equal(destination(config, '/api/v1/clients/1/accounts'), 'http://account.test:8083');
    assert.equal(destination(config, '/api/v1/transactions/1'), defaults.CLIENT_MANAGEMENT_URL);
    assert.equal(destination(config, '/api/v1/clients/1/document-analyses'), defaults.DOCUMENT_ANALYSIS_URL);
  });
});

test('query strings preserve service routing for collection requests', async () => {
  await configWith({ ACCOUNT_MANAGEMENT_URL: 'http://account.test:8083' }, 'serve', (config) => {
    const routes = [
      ['/api/v1/users?page=0&size=20', defaults.USER_MANAGEMENT_URL],
      ['/api/v1/audit-events?page=0&size=20', defaults.USER_MANAGEMENT_URL],
      ['/api/v1/me?refresh=true', defaults.USER_MANAGEMENT_URL],
      ['/api/v1/cases?page=0', defaults.CLIENT_REQUEST_URL],
      ['/api/v1/meetings?clientId=1', defaults.MEETING_COPILOT_URL],
      ['/api/v1/clients/1/accounts?page=0', 'http://account.test:8083'],
      ['/api/v1/accounts?page=0', 'http://account.test:8083'],
      ['/api/v1/clients/1/document-analyses?page=0', defaults.DOCUMENT_ANALYSIS_URL],
      ['/api/v1/users-export?page=0', defaults.CLIENT_MANAGEMENT_URL],
      ['/api/v1/lake/suggest?q=how', defaults.LAKE_AGENT_URL],
      ['/api/v1/lakes', defaults.CLIENT_MANAGEMENT_URL],
    ];
    for (const [url, target] of routes) assert.equal(destination(config, url), target, url);
  });
});

test('deployable builds still require gateway mode or an explicit demo-build opt-in', async () => {
  await assert.rejects(() => configWith({ VITE_API_MODE: 'mock' }, 'build', () => {}), /Refusing to build/);
  await configWith({ VITE_API_MODE: 'mock', VITE_ALLOW_MOCK_BUILD: 'true' }, 'build', () => {});
  await configWith({}, 'build', () => {});
});
