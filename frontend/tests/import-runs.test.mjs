import assert from 'node:assert/strict';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { beforeEach, test } from 'node:test';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { MOCK_USER_IDS as ids } from '../src/mock/seed.ts';
import { ImportRunStatusPill, OutcomePill } from '../src/components/ui/Badge.tsx';
import { formatBytes, formatDuration } from '../src/lib/format.ts';
import { failureStage, fileFormat, NO_FILE } from '../src/pages/imports/importRunText.ts';

const storage = new Map();
globalThis.localStorage = { getItem: (key) => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value) };
const { mockOpenSession, mockTransport, resetMockDb } = await import('../src/mock/server.ts');
const { ImportRunsPage } = await import('../src/pages/imports/ImportRunsPage.tsx');
const { ImportRunPage } = await import('../src/pages/imports/ImportRunPage.tsx');
beforeEach(() => resetMockDb());

function get(path, user = ids.alex) {
  return mockTransport({
    method: 'GET',
    path,
    body: undefined,
    headers: { Authorization: `Bearer ${mockOpenSession(user)}`, 'X-Correlation-ID': 'import-runs-test' },
  });
}

const FILE_NAME = /^transactions_\d{4}-\d{2}-\d{2}T\d{4}\.(csv|xlsx)$/;
const text = (html) =>
  html
    .replace(/<[^>]+>/g, '')
    .replaceAll('&#x27;', "'")
    .replaceAll('&amp;', '&');

async function runs() {
  return (await get('/api/v1/import-runs?page=0&size=20')).body.items;
}

test('an admin lists one run per bank file, newest first, without their rejected lines', async () => {
  const response = await get('/api/v1/import-runs?page=0&size=20');
  assert.equal(response.status, 200);
  const items = response.body.items;
  assert.deepEqual(
    items.map((r) => r.status),
    [
      'RUNNING',
      'SUCCEEDED',
      'SKIPPED',
      'PARTIALLY_SUCCESSFUL',
      'FAILED',
      'FAILED',
      'FAILED',
      'SUCCEEDED',
      'FAILED',
      'PARTIALLY_SUCCESSFUL',
    ],
  );
  assert.ok(items.every((r, i) => i === 0 || r.startedAt < items[i - 1].startedAt));
  assert.ok(items.every((r) => !('rejections' in r)));
  assert.ok(items.every((r) => r.file === null || FILE_NAME.test(r.file.name)));
  assert.deepEqual(response.body.page, { page: 0, size: 20, totalElements: 10, totalPages: 1, hasNext: false, hasPrevious: false });
});

test('the mocks cover each kind of bank file', async () => {
  const [running, succeeded, skipped, partial, corrupted, unsupported, unreachable, original, allRejected, saveFailed] = await runs();

  assert.deepEqual([running.file.sha256, running.file.format, running.file.expectedRecordCount], [null, null, null]);
  assert.deepEqual([succeeded.file.format, succeeded.file.expectedRecordCount, succeeded.processedCount], ['CSV_V1', 42, 42]);
  assert.match(succeeded.file.sha256, /^[0-9a-f]{64}$/);

  // The bank sent an earlier file again: same name and hash, nothing written.
  assert.deepEqual(skipped.file, original.file);
  assert.equal(original.status, 'SUCCEEDED');
  assert.deepEqual([skipped.processedCount, skipped.failure.category], [0, 'DUPLICATE_FILE']);

  assert.deepEqual([partial.processedCount, partial.acceptedCount, partial.rejectedCount, partial.failure], [57, 50, 7, null]);
  assert.deepEqual(corrupted.failure, {
    stage: 'VALIDATE',
    category: 'RECORD_COUNT_MISMATCH',
    detail: 'The trailer says 12 records, but the file has 7',
    lineNumber: 9,
    pageIndex: null,
  });
  assert.equal(corrupted.file.expectedRecordCount, 12);
  assert.match(unsupported.file.name, /\.xlsx$/);
  assert.deepEqual(
    [unsupported.file.format, unsupported.failure.stage, unsupported.failure.category],
    ['XLSX', 'VALIDATE', 'UNSUPPORTED_FORMAT'],
  );
  assert.equal(unreachable.file, null);
  assert.deepEqual([unreachable.failure.stage, unreachable.failure.category], ['FETCH', 'SOURCE_UNAVAILABLE']);
  assert.deepEqual([allRejected.acceptedCount, allRejected.rejectedCount, allRejected.failure], [0, 6, null]);
  assert.equal(saveFailed.failure.stage, 'SAVE');
});

test('a run and its rejected lines are read by ID, page by page, in line order', async () => {
  const partial = (await runs()).find((r) => r.status === 'PARTIALLY_SUCCESSFUL');
  const run = await get(`/api/v1/import-runs/${partial.runId}`);
  assert.equal(run.status, 200);
  assert.deepEqual(run.body, partial);

  const first = await get(`/api/v1/import-runs/${partial.runId}/rejections?page=0&size=3`);
  assert.equal(first.status, 200);
  assert.deepEqual(
    first.body.items.map((x) => [x.lineNumber, x.fieldName, x.reasonCode]),
    [
      [4, 'amount', 'INVALID_MONEY'],
      [9, 'account_id', 'UNKNOWN_ACCOUNT'],
      [15, null, 'MALFORMED_LINE'],
    ],
  );
  assert.equal(first.body.items[2].sourceRecordKey, null);
  assert.deepEqual(first.body.page, { page: 0, size: 3, totalElements: 7, totalPages: 3, hasNext: true, hasPrevious: false });
  const last = await get(`/api/v1/import-runs/${partial.runId}/rejections?page=2&size=3`);
  assert.deepEqual(
    last.body.items.map((x) => [x.lineNumber, x.fieldName, x.reasonCode]),
    [[52, 'bank_transaction_id', 'MISSING_REQUIRED_FIELD']],
  );
});

test('agents may not read import runs, and an unknown run is not found', async () => {
  const runId = (await runs())[0].runId;
  for (const path of ['/api/v1/import-runs', `/api/v1/import-runs/${runId}`, `/api/v1/import-runs/${runId}/rejections`]) {
    assert.equal((await get(path, ids.maya)).status, 403, path);
  }
  assert.equal((await get('/api/v1/import-runs/00000000-0000-4000-8000-000000000000')).status, 404);
  assert.equal((await get('/api/v1/import-runs/00000000-0000-4000-8000-000000000000/rejections')).status, 404);
});

test('each run status reads as text with its own tone, and a skipped file is not red', () => {
  const html = (status) => renderToStaticMarkup(createElement(ImportRunStatusPill, { status }));
  assert.match(html('RUNNING'), /bg-sky-50[^>]*>Running</);
  assert.match(html('SUCCEEDED'), /bg-emerald-50[^>]*>Succeeded</);
  assert.match(html('PARTIALLY_SUCCESSFUL'), /bg-amber-50[^>]*>Partially successful</);
  assert.match(html('FAILED'), /bg-rose-50[^>]*>Failed</);
  assert.match(html('SKIPPED'), /bg-slate-100[^>]*>Skipped</);
});

test('a partly kept import run reads as partially successful in the audit log, not as failed', () => {
  const html = renderToStaticMarkup(createElement(OutcomePill, { outcome: 'PARTIALLY_SUCCESSFUL' }));
  assert.match(html, /bg-amber-50[^>]*>Partially successful</);
});

test('a duration reads in seconds, minutes or hours, and is blank while running', () => {
  const start = '2026-11-02T01:00:00Z';
  assert.equal(formatDuration(start, '2026-11-02T01:00:04.400Z'), '4s');
  assert.equal(formatDuration(start, '2026-11-02T01:03:05Z'), '3m 05s');
  assert.equal(formatDuration(start, '2026-11-02T02:02:00Z'), '1h 02m');
  assert.equal(formatDuration(start, null), '—');
});

test('a file size reads in bytes, KB or MB', () => {
  assert.equal(formatBytes(812), '812 B');
  assert.equal(formatBytes(8_804), '8.6 KB');
  assert.equal(formatBytes(2_450_000), '2.34 MB');
});

test('a failure names its stage in words, and a detected format reads plainly', () => {
  const failure = (stage) => ({ stage, category: 'X', detail: null, lineNumber: null, pageIndex: null });
  assert.equal(failureStage(failure('FETCH'), true), 'Reading the file');
  assert.equal(failureStage(failure('FETCH'), false), 'Reaching the file server');
  assert.equal(failureStage(failure('VALIDATE'), true), 'Checking the file');
  assert.equal(failureStage(failure('SAVE'), true), 'Saving');
  assert.equal(fileFormat('CSV_V1'), 'CSV v1');
  assert.equal(fileFormat('XLSX'), 'Excel workbook (XLSX)');
  assert.equal(fileFormat('PARQUET'), 'PARQUET');
});

test('the runs page puts the file first, with status, timing, counts and size', async () => {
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
  const headers = [...html.matchAll(/<th[^>]*>([^<]*)<\/th>/g)].map((m) => m[1]);
  assert.deepEqual(headers, ['File', 'Status', 'Received (SGT) / Duration', 'Read · Accepted · Rejected', 'Size']);
  assert.match(html, /runs are kept for 30 days\./);
  for (const run of data.items) {
    assert.ok(html.includes(`href="/app/import-runs/${run.runId}"`), run.runId);
    if (run.file) assert.ok(html.includes(run.file.name), run.file.name);
  }
  const body = text(html);
  assert.ok(body.includes(NO_FILE));
  for (const label of ['Skipped', 'Partially successful', 'RECORD_COUNT_MISMATCH', 'UNSUPPORTED_FORMAT', 'DUPLICATE_FILE']) {
    assert.ok(body.includes(label), label);
  }
  assert.ok(body.includes('57 · 50 · 7'));
  assert.ok(body.includes('8.6 KB'));
  assert.match(body, /Showing.*1–10.*of.*10.*runs/s);
});

function renderRun(run, rejections) {
  const client = new QueryClient();
  client.setQueryData(['import-runs', 'run', run.runId], run);
  client.setQueryData(['import-runs', 'rejections', run.runId, 0], rejections);
  return renderToStaticMarkup(
    createElement(
      QueryClientProvider,
      { client },
      createElement(
        MemoryRouter,
        { initialEntries: [`/app/import-runs/${run.runId}`] },
        createElement(Routes, null, createElement(Route, { path: '/app/import-runs/:runId', element: createElement(ImportRunPage) })),
      ),
    ),
  );
}

async function detail(pick) {
  const run = (await runs()).find(pick);
  const rejections = (await get(`/api/v1/import-runs/${run.runId}/rejections?page=0&size=50`)).body;
  return { run, html: renderRun(run, rejections) };
}

test('a corrupted file shows its name, size, format, hash, trailer count and the line that failed', async () => {
  const { run, html } = await detail((r) => r.failure?.category === 'RECORD_COUNT_MISMATCH');
  const body = text(html);
  assert.match(html, new RegExp(`<h1[^>]*><span[^>]*>${run.file.name}</span></h1>`));
  assert.ok(body.includes('Detected formatCSV v1'));
  assert.ok(body.includes('Size1.2 KB'));
  assert.ok(html.includes(`title="${run.file.sha256}"`), 'the full hash is in the title');
  assert.ok(!body.includes(run.file.sha256), 'the hash is shown shortened');
  assert.ok(body.includes('Expected (trailer)12Read0'));
  assert.ok(body.includes('StageChecking the file'));
  assert.ok(body.includes('CategoryRECORD_COUNT_MISMATCH'));
  assert.ok(body.includes('Line9'));
  assert.ok(body.includes('The file was not imported, so no lines were checked.'));
});

test('rejected lines are a table of line, transaction ID, field and reason', async () => {
  const { html } = await detail((r) => r.status === 'PARTIALLY_SUCCESSFUL' && !r.failure);
  const table = html.slice(html.indexOf('<caption class="sr-only">Rejected lines</caption>'));
  const headers = [...table.matchAll(/<th[^>]*>([^<]*)<\/th>/g)].map((m) => m[1]);
  assert.deepEqual(headers, ['Line', 'Transaction ID', 'Field', 'Reason']);
  const body = text(table);
  assert.ok(body.includes('15——MALFORMED_LINEThe line has 9 fields; the header has 10'));
  assert.ok(body.includes('22SIM-5893472-20occurred_atINVALID_FIELD_FORMAT'));
});

test('a run that could not reach the file server, and a file sent again, say so', async () => {
  const unreachable = text((await detail((r) => r.file === null)).html);
  assert.ok(unreachable.includes(`File${NO_FILE}`));
  assert.ok(unreachable.includes('StageReaching the file server'));
  assert.ok(unreachable.includes('No file was picked up.'));

  const skipped = text((await detail((r) => r.status === 'SKIPPED')).html);
  assert.ok(skipped.includes('Why it was skipped'));
  assert.ok(skipped.includes('CategoryDUPLICATE_FILE'));
  assert.ok(!skipped.includes('Failure'));
  assert.ok(skipped.includes('The file was skipped, so no lines were read.'));
});
