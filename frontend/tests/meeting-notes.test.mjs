import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  BUILT_IN_MEETINGS_TEXT,
  calendarAction,
  calendarStateText,
  evidenceText,
  firefliesStateText,
  formatDuration,
  formatOffset,
  lookupMessage,
  meetingEvidence,
  newestFirst,
  nextMeetingText,
  noMeetingsText,
  noteCountsLine,
  recordingLabel,
} from '../src/components/cases/meetingNotes.ts';

const note = {
  id: 'n1',
  title: 'Card call',
  startedAt: '2026-10-08T02:00:00Z',
  statements: [
    { type: 'CARD_STATUS', quote: 'My card is still with me', atSeconds: 724 },
    { type: 'DISPUTE_REASON', quote: 'I was charged twice', atSeconds: 30 },
    { type: 'DOCUMENT_PROMISED', quote: 'I will email my statement', atSeconds: 58 },
    { type: 'OTHER', quote: 'Thank you', atSeconds: 70 },
  ],
};

test('seconds into the recording read as mm:ss', () => {
  assert.equal(formatOffset(724), '12:04');
  assert.equal(formatOffset(5), '00:05');
  assert.equal(formatOffset(3725.9), '62:05');
  assert.equal(formatOffset(-3), '00:00');
});

test('a duration reads in whole minutes, or nothing when unknown', () => {
  assert.equal(formatDuration(630), '11 min');
  assert.equal(formatDuration(20), '1 min');
  assert.equal(formatDuration(null), null);
});

test('only statements that answer a pending checklist item become evidence', () => {
  const evidence = meetingEvidence(
    [
      { code: 'CARD_STATUS', status: 'PENDING' },
      { code: 'DISPUTE_REASON', status: 'RECEIVED' },
      { code: 'STATEMENT', status: 'PENDING' },
    ],
    [note],
  );
  assert.deepEqual(Object.keys(evidence), ['CARD_STATUS']);
  assert.equal(evidence.CARD_STATUS[0].atSeconds, 724);
});

test('document promised and other statements never become evidence', () => {
  const evidence = meetingEvidence([{ code: 'STATEMENT', status: 'PENDING' }], [note]);
  assert.deepEqual(evidence, {});
});

test('evidence reads with the day, the time in the recording and the exact quote', () => {
  const [e] = meetingEvidence([{ code: 'CARD_STATUS', status: 'PENDING' }], [note]).CARD_STATUS;
  assert.equal(evidenceText(e), 'Said in the meeting on 8 Oct 2026 at 12:04: “My card is still with me”');
});

test('lookup states say why in plain words', () => {
  assert.equal(lookupMessage({ status: 'OK', message: null }), null);
  assert.equal(lookupMessage({ status: 'NOT_RUN', message: null }), null);
  assert.match(lookupMessage({ status: 'NO_CLIENT_EMAIL', message: null }), /no client email/);
  assert.equal(lookupMessage({ status: 'PARTIAL', message: 'Fireflies: limiting requests.' }), 'Fireflies: limiting requests.');
});

test('built-in example meetings are not described as a connection', () => {
  assert.equal(
    BUILT_IN_MEETINGS_TEXT,
    'This environment uses built-in example meetings. No Google Calendar or Fireflies account is connected.',
  );
});

test('Calendar states tell the agent what to do next', () => {
  assert.equal(calendarStateText('CONNECTED'), 'Connected through Gmail.');
  assert.equal(calendarStateText('RECONNECT_FOR_CALENDAR'), 'Reconnect Gmail and allow Calendar access to see meetings with clients.');
  assert.equal(calendarStateText('NOT_CONNECTED'), 'Connect Gmail first. Calendar access is requested with it.');
  assert.equal(calendarStateText('NOT_CONFIGURED'), 'Google is not set up for this environment yet.');
  assert.notEqual(calendarStateText('RECONNECT_FOR_CALENDAR'), calendarStateText('CONNECTED'));
  assert.equal(calendarAction('NOT_CONNECTED'), 'Connect');
  assert.equal(calendarAction('RECONNECT_FOR_CALENDAR'), 'Reconnect');
  assert.equal(calendarAction('CONNECTED'), null);
  assert.equal(calendarAction('NOT_CONFIGURED'), null);
});

test('a recording is either a transcript or calendar only', () => {
  assert.equal(recordingLabel({ hasTranscript: true }), 'Transcript');
  assert.equal(recordingLabel({ hasTranscript: false }), 'Calendar only');
});

test('the collapsed row counts checklist answers, commitments and amounts', () => {
  assert.equal(
    noteCountsLine({ statements: note.statements, agentCommitments: ['Waive the fee', 'Call back'], amounts: ['89.90'] }),
    '2 checklist answers · 2 commitments · S$89.90',
  );
  assert.equal(
    noteCountsLine({ statements: [note.statements[0]], agentCommitments: ['Call back'], amounts: ['10.00', '20.00'] }),
    '1 checklist answer · 1 commitment · S$10.00, S$20.00',
  );
});

test('the counts line leaves out what is zero and is empty for a bare note', () => {
  assert.equal(noteCountsLine({ statements: [note.statements[2]], agentCommitments: [], amounts: ['5.00'] }), 'S$5.00');
  assert.equal(noteCountsLine({ statements: [], agentCommitments: [], amounts: [] }), '');
});

test('the next meeting reads in Singapore time', () => {
  assert.equal(
    nextMeetingText({ title: 'Card review', startsAt: '2026-11-05T06:30:00Z' }),
    'Next meeting: Card review · Thu, 5 Nov, 2:30 pm',
  );
});

test('an empty lookup names the client and the window searched', () => {
  assert.equal(
    noMeetingsText('Jane Tan'),
    'No meetings with Jane Tan were found in the last 30 days before this case or the next 14 days.',
  );
});

test('meetings list newest first without reordering the original', () => {
  const items = [{ startedAt: '2026-10-01T00:00:00Z' }, { startedAt: '2026-10-09T00:00:00Z' }, { startedAt: '2026-10-05T00:00:00Z' }];
  assert.deepEqual(
    newestFirst(items).map((i) => i.startedAt),
    ['2026-10-09T00:00:00Z', '2026-10-05T00:00:00Z', '2026-10-01T00:00:00Z'],
  );
  assert.equal(items[0].startedAt, '2026-10-01T00:00:00Z');
});

test('Fireflies states say where to find the key and who it belongs to', () => {
  assert.equal(firefliesStateText('CONNECTED', 'a@example.com'), 'Connected as a@example.com.');
  assert.equal(firefliesStateText('CONNECTED', null), 'Connected.');
  assert.equal(
    firefliesStateText('NOT_CONNECTED', null),
    'Add your Fireflies API key to find recorded meetings with clients. You can find it in Fireflies under Integrations, then Fireflies API.',
  );
  assert.equal(firefliesStateText('NOT_CONFIGURED', null), 'Saving a Fireflies key is not set up for this environment yet.');
});
