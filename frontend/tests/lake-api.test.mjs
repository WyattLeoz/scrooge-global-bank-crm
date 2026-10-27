import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { configureTransport, setAccessToken, setTransport } from '../src/api/http.ts';
import { lakeAgent } from '../src/api/lake.ts';

let sent;

beforeEach(() => {
  configureTransport({ apiBaseUrl: '/api' });
  setAccessToken('token-1');
  setTransport(async (req) => {
    sent = req;
    return { status: 200, headers: {}, body: { suggestions: [], questions: [] } };
  });
});

test('a question travels with the last turns of the conversation and the signed-in token', async () => {
  await lakeAgent.ask('And by agent?', [{ question: 'How many open cases?', answer: '8 open.' }]);
  assert.equal(sent.method, 'POST');
  assert.equal(sent.url, '/api/v1/lake/ask');
  assert.deepEqual(JSON.parse(JSON.stringify(sent.body)), {
    question: 'And by agent?',
    history: [{ question: 'How many open cases?', answer: '8 open.' }],
  });
  assert.equal(sent.headers.Authorization, 'Bearer token-1');
});

test('a long answer is fetched by its job once ready', async () => {
  const replies = [
    { status: 202, headers: {}, body: { jobId: 'j1', status: 'running' } },
    { status: 202, headers: {}, body: { jobId: 'j1', status: 'running' } },
    { status: 200, headers: {}, body: { id: 'a1', answer: 'Done.', queries: [] } },
  ];
  const urls = [];
  setTransport(async (req) => {
    urls.push(req.url);
    return replies.shift();
  });
  const { ask } = await import('../src/api/lake.ts').then((m) => ({ ask: m.lakeAgent.ask }));
  const answer = await ask('Slow?', [], async () => {});
  assert.equal(answer.answer, 'Done.');
  assert.deepEqual(urls, ['/api/v1/lake/ask', '/api/v1/lake/ask/j1', '/api/v1/lake/ask/j1']);
});

test('progress passes on the steps taken so far, and asks the service to come back quickly', async () => {
  const replies = [
    { status: 202, headers: {}, body: { jobId: 'j2', status: 'running', steps: [] } },
    { status: 202, headers: {}, body: { jobId: 'j2', status: 'running', steps: [{ kind: 'query', text: 'Counting cases', rows: 3 }] } },
    { status: 200, headers: {}, body: { id: 'a2', answer: 'Done.', queries: [] } },
  ];
  const bodies = [];
  setTransport(async (req) => {
    bodies.push(req.body);
    return replies.shift();
  });
  const heard = [];
  const answer = await lakeAgent.ask(
    'Slow?',
    [],
    async () => {},
    (steps) => heard.push(steps.map((s) => s.text)),
  );
  assert.equal(answer.answer, 'Done.');
  assert.deepEqual(heard, [[], ['Counting cases']]);
  assert.equal(JSON.parse(JSON.stringify(bodies[0])).wait, 1);
});

test('suggestions are asked for with what has been typed', async () => {
  await lakeAgent.suggest('which ag');
  assert.equal(sent.url, '/api/v1/lake/suggest?q=which+ag');
});

test('reviews are fetched for everyone or one Admin, and one answer by its id', async () => {
  await lakeAgent.reviews();
  assert.equal(sent.url, '/api/v1/lake/reviews');
  await lakeAgent.reviews('user-2');
  assert.equal(sent.url, '/api/v1/lake/reviews?by=user-2');
  await lakeAgent.review('a/1');
  assert.equal(sent.url, '/api/v1/lake/reviews/a%2F1');
});

test("a triage is posted to the answer's review", async () => {
  await lakeAgent.triage('a/1', { test: 'answer', overruled: ['concise'], sql: 'SELECT 1' });
  assert.equal(sent.url, '/api/v1/lake/reviews/a%2F1/triage');
  assert.equal(sent.method, 'POST');
  assert.deepEqual(JSON.parse(JSON.stringify(sent.body)), { test: 'answer', overruled: ['concise'], sql: 'SELECT 1' });
});

test('feedback and saved tests name the answer they are about', async () => {
  await lakeAgent.feedback('a1', false);
  assert.deepEqual(JSON.parse(JSON.stringify(sent.body)), { id: 'a1', helpful: false });
  await lakeAgent.saveTest('a1');
  assert.equal(sent.url, '/api/v1/lake/tests');
  assert.deepEqual(JSON.parse(JSON.stringify(sent.body)), { id: 'a1' });
});
