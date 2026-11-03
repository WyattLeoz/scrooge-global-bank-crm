import assert from 'node:assert/strict';
import { test } from 'node:test';
import { buildFollowUps, followUpsFromBoard, whenLabel } from '../src/lib/followUps.ts';

const TODAY = '2026-11-02';
const client = (id, firstName, dateOfBirth) => ({
  clientId: id,
  firstName,
  lastName: 'Tan',
  dateOfBirth,
  createdAt: '2025-03-01T02:00:00Z',
  lifecycle: 'ACTIVE',
});
const callback = (id, clientId, dueAt, overrides = {}) => ({
  itemId: id,
  kind: 'CALLBACK',
  client: { clientId },
  whyInQueue: `Why ${id}`,
  dueAt,
  overdue: false,
  ...overrides,
});
const note = (id, clientId, clientName, body, remindOn) => ({ noteId: id, clientId, clientName, body, remindOn });
const build = (overrides) => buildFollowUps({ today: TODAY, clients: [], queue: [], notes: [], states: [], ...overrides });

test('each client shows once, in the column of their most pressing reason, with every reason', () => {
  const items = build({
    clients: [client('amelia', 'Amelia', '1990-11-06'), client('ben', 'Ben', '1990-11-04'), client('carl', 'Carl', '1990-06-01')],
    notes: [note('p', 'amelia', 'Amelia Tan', 'I promised: send the FD rates by 30 Oct 2026.', '2026-10-30')],
    queue: [callback('cb-amelia', 'amelia', '2026-11-02T08:00:00Z'), callback('cb-today', 'carl', '2026-11-02T08:00:00Z')],
  });
  assert.deepEqual(
    items.map((f) => [f.clientId, f.clientName, f.column, f.reasons.map((r) => r.kind)]),
    [
      ['amelia', 'Amelia Tan', 'OVERDUE', ['PROMISE', 'CALLBACK', 'BIRTHDAY']],
      ['carl', 'Carl Tan', 'TODAY', ['CALLBACK']],
      ['ben', 'Ben Tan', 'WEEK', ['BIRTHDAY']],
    ],
  );
  const reason = items[0].reasons[1];
  assert.ok(reason.queueItem && !reason.reminder);
  assert.ok(items[0].reasons[0].reminder && !items[0].reasons[0].queueItem);
});

test("callbacks take the client's name from the Agent's clients, within the week only", () => {
  const items = build({
    clients: [client('a', 'Aisha', '1990-06-01'), client('b', 'Ben', '1990-06-01'), client('d', 'Dev', '1990-06-01')],
    queue: [
      callback('late', 'a', '2026-10-31T08:00:00Z', { overdue: true }),
      callback('far', 'b', '2026-11-30T02:00:00Z'),
      // Later today, but past its time already: the service says it is overdue.
      callback('passed', 'd', '2026-11-02T01:00:00Z', { overdue: true }),
    ],
  });
  assert.deepEqual(
    items.map((f) => [f.clientId, f.clientName, f.column]),
    [
      ['a', 'Aisha Tan', 'OVERDUE'],
      ['d', 'Dev Tan', 'OVERDUE'],
    ],
  );
});

test("a callback for a client not among the Agent's clients is left out", () => {
  const items = build({
    clients: [client('mine', 'Mia', '1990-06-01'), { ...client('gone', 'Gus', '1990-06-01'), lifecycle: 'DELETED' }],
    queue: [
      callback('mine', 'mine', '2026-11-03T02:00:00Z'),
      callback('moved', 'someone-elses', '2026-11-02T02:00:00Z'),
      callback('deleted', 'gone', '2026-11-02T02:00:00Z'),
    ],
  });
  assert.deepEqual(
    items.map((f) => [f.clientId, f.clientName, f.column]),
    [['mine', 'Mia Tan', 'WEEK']],
  );
});

test('done reasons are left out and snoozed ones wait for their day', () => {
  const items = build({
    notes: [
      note('done', 'c1', 'Done', 'Call back', TODAY),
      note('snoozed', 'c2', 'Snoozed', 'Ask again', TODAY),
      note('open', 'c3', 'Open', 'Still open', TODAY),
    ],
    states: [
      { clientId: 'c1', key: 'NOTE:done', status: 'DONE', snoozedUntil: null, updatedAt: '2026-11-02T00:00:00Z' },
      { clientId: 'c2', key: 'NOTE:snoozed', status: 'SNOOZED', snoozedUntil: '2026-11-04', updatedAt: '2026-11-02T00:00:00Z' },
    ],
  });
  assert.deepEqual(
    items.map((f) => f.clientName),
    ['Open'],
  );
});

test('when a reason is reads from today', () => {
  assert.equal(whenLabel({ date: TODAY }, TODAY), 'today');
  assert.equal(whenLabel({ date: '2026-10-30' }, TODAY), '3d late');
  assert.equal(whenLabel({ date: '2026-11-03' }, TODAY), 'tomorrow');
  assert.equal(whenLabel({ date: '2026-11-06' }, TODAY), 'Fri');
});

const openCase = (caseNumber, clientRef, overrides = {}) => ({
  caseNumber,
  clientRef,
  clientName: 'Amy Tan',
  category: 'TRANSACTION_DISPUTE',
  status: 'IN_REVIEW',
  dueAt: '2026-11-03T09:00:00Z',
  deadline: 'DUE_SOON',
  ...overrides,
});
const completed = (caseNumber, clientRef, completedAt) => ({
  caseNumber,
  clientRef,
  clientName: 'Ben Tan',
  category: 'PERSONAL_DETAILS_CHANGE',
  completedAt,
});

const ben = client('b', 'Ben', '1990-06-01');

test('a completed case brings a check-in three days later, until it is done', () => {
  // Completed on 30 Oct in Singapore, so the check-in is due 2 Nov: today.
  const cases = { open: [], completed: [completed('CASE-2026-1007', 'b', '2026-10-30T03:00:00Z')] };
  const [checkIn] = build({ clients: [ben], cases });
  assert.equal(checkIn.clientId, 'b');
  assert.equal(checkIn.column, 'TODAY');
  assert.equal(checkIn.reasons[0].kind, 'CASE_FIXED');
  assert.equal(checkIn.reasons[0].reminder.key, 'CASE_FIXED:CASE-2026-1007');
  assert.match(checkIn.reasons[0].title, /personal details change CASE-2026-1007/);

  const done = { clientId: 'b', key: 'CASE_FIXED:CASE-2026-1007', status: 'DONE', snoozedUntil: null };
  assert.deepEqual(build({ clients: [ben], cases, states: [done] }), []);
  // Completed yesterday: not yet.
  const yesterday = { open: [], completed: [completed('CASE-2026-1008', 'b', '2026-11-01T03:00:00Z')] };
  assert.deepEqual(build({ clients: [ben], cases: yesterday })[0].column, 'WEEK');
});

test('a check-in is only for a client still with the Agent, and never for one who asked not to be contacted', () => {
  const cases = { open: [], completed: [completed('CASE-2026-1007', 'b', '2026-10-30T03:00:00Z')] };
  // Ben moved to another Agent after his case was completed.
  assert.deepEqual(build({ cases }), []);
  assert.deepEqual(build({ clients: [ben], cases, closed: new Set(['b']) }), []);
  // His other reasons stay: only the check-in is left out.
  const later = note('n', 'b', 'Ben Tan', 'Send the new card PIN mailer', TODAY);
  const [only] = build({ clients: [ben], notes: [later], cases, closed: new Set(['b']) });
  assert.deepEqual(
    only.reasons.map((r) => r.kind),
    ['NOTE'],
  );
});

test('a check-in handed over with the client asks the new Agent to introduce themselves, and leads to the client', () => {
  const handed = { ...completed('CASE-2026-1007', 'b', '2026-10-30T03:00:00Z'), handedOver: true };
  const [reason] = build({ clients: [ben], cases: { open: [], completed: [handed] } })[0].reasons;
  assert.equal(reason.kind, 'CASE_FIXED');
  assert.equal(reason.title, 'Introduce yourself after personal details change CASE-2026-1007');
  assert.match(reason.why, /before they moved to you/);
  // The case stays with the Agent who completed it, so the new Agent can't open it.
  assert.equal(reason.reminder.href, '/app/clients/b');
});

test("a client's open cases ride along with their follow-up, and none show without a reason to follow up", () => {
  const amy = note('n1', 'a', 'Amy Tan', 'Call about the fixed deposit', TODAY);
  const cases = { open: [openCase('CASE-2026-1001', 'a'), openCase('CASE-2026-1002', 'z')], completed: [] };
  const items = build({ notes: [amy], cases });
  assert.equal(items.length, 1);
  assert.deepEqual(
    items[0].openCases.map((c) => c.caseNumber),
    ['CASE-2026-1001'],
  );
  assert.deepEqual(build({ notes: [amy] })[0].openCases, []);
});

test("the server's merged board shows the same reasons, titles and reminder keys as the browser worked out", () => {
  const promise = note('p', 'amelia', 'Amelia Tan', 'I promised: send the FD rates by 30 Oct 2026.', '2026-10-30');
  const queued = callback('cb-amelia', 'amelia', '2026-11-02T08:00:00Z');
  const fixed = {
    caseNumber: 'CASE-2026-0042',
    clientRef: 'amelia',
    clientName: 'Amelia Tan',
    category: 'TRANSACTION_DISPUTE',
    completedAt: '2026-10-30T02:00:00Z',
    handedOver: false,
  };
  const open = {
    caseNumber: 'CASE-2026-0050',
    clientRef: 'amelia',
    clientName: 'Amelia Tan',
    category: 'GENERAL_ENQUIRY',
    status: 'IN_REVIEW',
    dueAt: null,
    deadline: null,
  };
  const legacy = build({
    clients: [client('amelia', 'Amelia', '1971-11-06')],
    notes: [promise],
    queue: [queued],
    cases: { open: [open], completed: [fixed] },
  });
  const merged = followUpsFromBoard({
    today: TODAY,
    items: [
      {
        clientId: 'amelia',
        clientName: 'Amelia Tan',
        column: 'OVERDUE',
        date: '2026-10-30',
        reasons: [
          { id: 'memory:NOTE:p', kind: 'PROMISE', column: 'OVERDUE', date: '2026-10-30', reminderKey: 'NOTE:p', note: promise },
          {
            id: 'memory:CASE_FIXED:CASE-2026-0042',
            kind: 'CASE_FIXED',
            column: 'TODAY',
            date: TODAY,
            reminderKey: 'CASE_FIXED:CASE-2026-0042',
            completedCase: fixed,
          },
          // Client memory reasons come before callbacks on the same day, as the server orders them.
          { id: 'callback:cb-amelia', kind: 'CALLBACK', column: 'TODAY', date: TODAY, callback: queued },
          {
            id: 'memory:MILESTONE:2026-11-06',
            kind: 'MILESTONE',
            column: 'WEEK',
            date: '2026-11-06',
            reminderKey: 'MILESTONE:2026-11-06',
            age: 55,
          },
        ],
        openCases: [open],
      },
    ],
    openCases: [open],
    unavailable: [],
  });
  const shape = (items) =>
    items.map((f) => [
      f.clientId,
      f.column,
      f.date,
      f.openCases.map((c) => c.caseNumber),
      f.reasons.map((r) => [r.id, r.kind, r.column, r.date, r.title, r.why, r.reminder?.key ?? null, r.reminder?.href ?? null]),
    ]);
  assert.deepEqual(shape(merged), shape(legacy));
});
