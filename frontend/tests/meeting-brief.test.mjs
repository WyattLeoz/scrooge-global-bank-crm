import assert from 'node:assert/strict';
import { test } from 'node:test';
import { buildBrief, dueLabel, endedAgo, meetingWhen, notetakerOffer } from '../src/lib/meetingBrief.ts';

const NOW = new Date('2026-11-01T04:00:00Z'); // Sunday 1 Nov, 12:00 in Singapore

test('a meeting reads as now, today, tomorrow or its day, in Singapore time', () => {
  assert.equal(meetingWhen({ startsAt: '2026-11-01T03:50:00Z', endsAt: '2026-11-01T04:30:00Z' }, NOW), 'Now');
  assert.equal(meetingWhen({ startsAt: '2026-11-01T07:00:00Z', endsAt: null }, NOW), 'Today, 15:00');
  assert.equal(meetingWhen({ startsAt: '2026-11-02T02:00:00Z', endsAt: '2026-11-02T02:45:00Z' }, NOW), 'Tomorrow, 10:00');
  assert.equal(meetingWhen({ startsAt: '2026-11-04T07:00:00Z', endsAt: null }, NOW), 'Wed 4 Nov, 15:00');
  // 23:30 UTC on 1 Nov is already 2 Nov in Singapore.
  assert.equal(meetingWhen({ startsAt: '2026-11-01T23:30:00Z', endsAt: null }, NOW), 'Tomorrow, 07:30');
});

test('a meeting that ended reads in minutes or hours the same day, else by its day', () => {
  assert.equal(endedAgo({ startsAt: '2026-11-01T03:00:00Z', endsAt: '2026-11-01T03:59:30Z' }, NOW), 'ended 1 minute ago');
  assert.equal(endedAgo({ startsAt: '2026-11-01T03:00:00Z', endsAt: '2026-11-01T03:40:00Z' }, NOW), 'ended 20 minutes ago');
  assert.equal(endedAgo({ startsAt: '2026-11-01T00:00:00Z', endsAt: '2026-11-01T01:00:00Z' }, NOW), 'ended 3 hours ago');
  assert.equal(endedAgo({ startsAt: '2026-10-31T06:00:00Z', endsAt: '2026-10-31T07:00:00Z' }, NOW), 'ended yesterday at 15:00');
  assert.equal(endedAgo({ startsAt: '2026-10-30T06:00:00Z', endsAt: null }, NOW), 'ended Fri 30 Oct at 14:00');
});

test('the brief has pinned facts, what is due by the meeting day, open cases and the last contact', () => {
  const note = (body, extra = {}) => ({
    noteId: body,
    clientId: 'c-1',
    authorId: 'a',
    body,
    pinned: false,
    createdAt: '',
    updatedAt: '',
    recordVersion: 1,
    ...extra,
  });
  const notes = [
    note('Prefers WhatsApp', { pinned: true }),
    note('I promised: Send new FD rates by 6 Nov 2026', { kind: 'FOLLOW_UP', remindOn: '2026-11-06' }),
    note("Daughter's wedding (March 2027)", { kind: 'FAMILY', remindOn: '2027-02-15' }),
    note('Call about the card', { remindOn: '2026-10-28' }),
  ];
  const cases = [
    {
      caseNumber: 'CASE-2026-1010',
      clientRef: 'c-1',
      clientName: 'Amelia Tan',
      category: 'TRANSACTION_DISPUTE',
      status: 'IN_REVIEW',
      dueAt: '2026-11-04T04:00:00Z',
      deadline: null,
    },
    {
      caseNumber: 'CASE-2026-1011',
      clientRef: 'c-2',
      clientName: 'Kenji Watanabe',
      category: 'GENERAL_ENQUIRY',
      status: 'NEW',
      dueAt: null,
      deadline: null,
    },
  ];
  const attempt = { attemptId: 'x', occurredAt: '2026-10-20T03:00:00Z', channel: 'PHONE', outcome: 'CONNECTED' };

  const brief = buildBrief('c-1', '2026-11-06', '2026-11-01', notes, cases, attempt);

  assert.deepEqual(brief.pinned, ['Prefers WhatsApp']);
  assert.deepEqual(
    brief.due.map((d) => d.on),
    ['2026-10-28', '2026-11-06'],
  );
  assert.deepEqual(brief.cases, [{ caseNumber: 'CASE-2026-1010', text: 'Transaction dispute · In review · due Wed 4 Nov' }]);
  assert.equal(brief.lastContact, '12 days ago by phone: connected');
  assert.equal(buildBrief('c-1', '2026-11-06', '2026-11-01', [], [], null).lastContact, null);
  const done = buildBrief('c-1', '2026-11-06', '2026-11-01', notes, cases, attempt, new Set(['Call about the card']));
  assert.deepEqual(
    done.due.map((d) => d.on),
    ['2026-11-06'],
  );
});

test('a reminder already past is overdue, anything else is due on its day', () => {
  assert.equal(dueLabel('2026-10-28', '2026-11-01'), 'overdue since 28 Oct');
  assert.equal(dueLabel('2026-11-06', '2026-11-01'), 'due Fri 6 Nov');
});

test('the notetaker is offered for a Google Meet call with one client, from 15 minutes before it starts', () => {
  const meet = { startsAt: '2026-11-01T04:10:00Z', endsAt: '2026-11-01T04:40:00Z', googleMeet: true, notetaker: null };

  assert.deepEqual(notetakerOffer(meet, 1, NOW), { kind: 'send', again: null });
  assert.deepEqual(notetakerOffer({ ...meet, googleMeet: false }, 1, NOW), { kind: 'none' });
  assert.deepEqual(notetakerOffer({ ...meet, googleMeet: undefined }, 1, NOW), { kind: 'none' });
  assert.deepEqual(notetakerOffer(meet, 2, NOW), { kind: 'not-one-client', clients: 2 });
  // 12:16 in Singapore is 15 minutes before 12:31.
  assert.deepEqual(notetakerOffer({ ...meet, startsAt: '2026-11-01T04:31:00Z' }, 1, NOW), { kind: 'too-early', from: 'Today, 12:16' });
  assert.deepEqual(notetakerOffer({ ...meet, startsAt: '2026-11-01T04:15:00Z' }, 1, NOW), { kind: 'send', again: null });
});

test('a notetaker already sent is shown, and one that failed or was taken out can be sent again', () => {
  const meet = { startsAt: '2026-11-01T04:10:00Z', endsAt: '2026-11-01T04:40:00Z', googleMeet: true };
  const bot = (status) => ({ id: 'n-1', status, transcript: status === 'ENDED' });

  assert.equal(notetakerOffer({ ...meet, notetaker: bot('WAITING') }, 1, NOW).kind, 'sent');
  assert.equal(notetakerOffer({ ...meet, notetaker: bot('ENDED') }, 1, NOW).kind, 'sent');
  assert.deepEqual(notetakerOffer({ ...meet, notetaker: bot('FAILED') }, 1, NOW), { kind: 'send', again: 'FAILED' });
  assert.deepEqual(notetakerOffer({ ...meet, notetaker: bot('STOPPED') }, 1, NOW), { kind: 'send', again: 'STOPPED' });
});
