import assert from 'node:assert/strict';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { beforeEach, test } from 'node:test';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import { MOCK_USER_IDS as ids } from '../src/mock/seed.ts';
import { ImportRunStatusPill } from '../src/components/ui/Badge.tsx';
import { formatDuration } from '../src/lib/format.ts';

const storage = new Map();
globalThis.localStorage = { getItem: (key) => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value) };
const { mockOpenSession, mockTransport, resetMockDb } = await import('../src/mock/server.ts');
const { ImportRunsPage } = await import('../src/pages/imports/ImportRunsPage.tsx');
beforeEach(() => resetMockDb());

function get(path, user = ids.alex) {
  return mockTransport({
    method: 'GET',
    path,
    body: undefined,
    headers: { Authorization: `Bearer ${mockOpenSession(user)}`, 'X-Correlation-ID': 'import-runs-test' },
  });
}

test('an admin lists import runs newest first, without their rejected records', async () => {
  const response = await get('/api/v1/import-runs?page=0&size=20');
  assert.equal(response.status, 200);
  const runs = response.body.items;
  assert.deepEqual(
    runs.map((r) => r.status),
    ['RUNNING', 'SUCCEEDED', 'PARTIALLY_SUCCESSFUL', 'FAILED', 'FAILED', 'FAILED'],
  );
  assert.ok(runs.every((r, i) => i === 0 || r.startedAt < runs[i - 1].startedAt));
  assert.ok(runs.every((r) => !('rejections' in r)));
  assert.deepEqual(response.body.page, { page: 0, size: 20, totalElements: 6, totalPages: 1, hasNext: false, hasPrevious: false });
  assert.deepEqual(runs[3].failure, {
    stage: 'FETCH',
    category: 'MALFORMED_ENVELOPE',
    detail: 'The response was not valid JSON',
    pageIndex: 0,
  });
  assert.deepEqual([runs[4].acceptedCount, runs[4].rejectedCount, runs[4].failure], [0, 6, null]);
  assert.equal(runs[5].failure.stage, 'SAVE');
});

test('a run and its rejected records are read by ID, page by page', async () => {
  const partial = (await get('/api/v1/import-runs')).body.items.find((r) => r.status === 'PARTIALLY_SUCCESSFUL');
  const run = await get(`/api/v1/import-runs/${partial.runId}`);
  assert.equal(run.status, 200);
  assert.deepEqual(run.body, partial);

  const first = await get(`/api/v1/import-runs/${partial.runId}/rejections?page=0&size=1`);
  assert.equal(first.status, 200);
  assert.deepEqual(
    first.body.items.map((x) => x.reasonCode),
    ['INVALID_AMOUNT'],
  );
  assert.deepEqual(first.body.page, { page: 0, size: 1, totalElements: 2, totalPages: 2, hasNext: true, hasPrevious: false });
  const second = await get(`/api/v1/import-runs/${partial.runId}/rejections?page=1&size=1`);
  assert.deepEqual(
    second.body.items.map((x) => x.reasonCode),
    ['UNKNOWN_ACCOUNT'],
  );
});

test('agents may not read import runs, and an unknown run is not found', async () => {
  const runId = (await get('/api/v1/import-runs')).body.items[0].runId;
  for (const path of ['/api/v1/import-runs', `/api/v1/import-runs/${runId}`, `/api/v1/import-runs/${runId}/rejections`]) {
    assert.equal((await get(path, ids.maya)).status, 403, path);
  }
  assert.equal((await get('/api/v1/import-runs/00000000-0000-4000-8000-000000000000')).status, 404);
  assert.equal((await get('/api/v1/import-runs/00000000-0000-4000-8000-000000000000/rejections')).status, 404);
});

test('each run status reads as text with its own tone', () => {
  const html = (status) => renderToStaticMarkup(createElement(ImportRunStatusPill, { status }));
  assert.match(html('RUNNING'), /bg-sky-50[^>]*>Running</);
  assert.match(html('SUCCEEDED'), /bg-emerald-50[^>]*>Succeeded</);
  assert.match(html('PARTIALLY_SUCCESSFUL'), /bg-amber-50[^>]*>Partially successful</);
  assert.match(html('FAILED'), /bg-rose-50[^>]*>Failed</);
});

test('a duration reads in seconds, minutes or hours, and is blank while running', () => {
  const start = '2026-11-02T01:00:00Z';
  assert.equal(formatDuration(start, '2026-11-02T01:00:04.400Z'), '4s');
  assert.equal(formatDuration(start, '2026-11-02T01:03:05Z'), '3m 05s');
  assert.equal(formatDuration(start, '2026-11-02T02:02:00Z'), '1h 02m');
  assert.equal(formatDuration(start, null), '—');
});

test('the runs page lists each run with its counts and failure category', async () => {
  const data = (await get('/api/v1/import-runs?page=0&size=20')).body;
  const client = new QueryClient();
  client.setQueryData(['import-runs', 0], data);
  const html = renderToStaticMarkup(
    createElement(
      QueryClientProvider,
      { client },
      createElement(MemoryRouter, { initialEntries: ['/app/import-runs'] }, createElement(ImportRunsPage)),
    ),
  );
  assert.match(html, /every few minutes\. Runs are kept for 30 days\./);
  for (const run of data.items) assert.ok(html.includes(`href="/app/import-runs/${run.runId}"`), run.runId);
  assert.match(html, />MALFORMED_ENVELOPE</);
  assert.match(html, />INTERNAL_FAILURE</);
  assert.match(html, />Partially successful</);
  assert.match(html, /Showing.*1–6.*of.*6.*runs/s);
});
