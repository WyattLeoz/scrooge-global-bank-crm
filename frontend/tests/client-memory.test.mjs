import assert from 'node:assert/strict';
import { test } from 'node:test';
import { atLabel, guessAgentSpeaker, issueCase, momentNote, promiseNote, speakersOf, whenLabel } from '../src/lib/clientMemory.ts';
import { mockMemoryReading, mockNotetakerTranscript } from '../src/mock/clientMemory.ts';

test('speakers are found the way the case service finds them, in order of first appearance', () => {
  const vtt =
    'WEBVTT\n\n1\n00:00:03.120 --> 00:00:05.000\n<v Maya Lim>Hi Mrs Tan.</v>\n\n00:01:02.000 --> 00:01:09.000\n<v.loud Amelia Tan>Hello!</v>\n';
  assert.deepEqual(speakersOf(vtt), ['Maya Lim', 'Amelia Tan']);

  const srt = '1\n00:00:01,000 --> 00:00:04,000\nMaya Lim: Rates by Friday.\n';
  assert.deepEqual(speakersOf(srt), ['Maya Lim']);

  const plain =
    '[00:12] Maya Lim: Morning!\nAmelia Tan (01:05): My FD matures.\nAnd more.\nMaya Lim - 02:10\nSure.\n03:00 Amelia  Tan\nOk.';
  assert.deepEqual(speakersOf(plain), ['Maya Lim', 'Amelia Tan']);

  assert.deepEqual(speakersOf('Note: call her back.\nAction items: none\nMet Mrs Tan today.'), []);
});

test("the Agent's own speaker is guessed by full name, then first name", () => {
  const me = { firstName: 'Maya', lastName: 'Lim' };
  assert.equal(guessAgentSpeaker(['Amelia Tan', 'Maya Lim'], me), 'Maya Lim');
  assert.equal(guessAgentSpeaker(['Amelia Tan', 'Maya'], me), 'Maya');
  assert.equal(guessAgentSpeaker(['Amelia Tan', 'Ben Ong'], me), null);
});

test('dates and times read naturally', () => {
  assert.equal(whenLabel('2027-03-01', 'MONTH'), 'March 2027');
  assert.equal(whenLabel('2026-12-12', 'DAY'), '12 Dec 2026');
  assert.equal(atLabel(285), '04:45');
  assert.equal(atLabel(null), '');
});

test('a kept moment and promise become notes that say where they came from', () => {
  const moment = momentNote(
    {
      kind: 'FAMILY',
      about: "Daughter Rachel's wedding",
      quote: 'getting married in March',
      atSeconds: 70,
      happensOn: '2027-03-01',
      precision: 'MONTH',
      remindOn: '2027-02-15',
    },
    '2026-10-31',
    '2027-02-20',
  );
  assert.deepEqual(moment, {
    body: "Daughter Rachel's wedding (March 2027). From our conversation on 31 Oct 2026: “getting married in March”",
    kind: 'FAMILY',
    pinned: false,
    remindOn: '2027-02-20',
  });

  const promise = promiseNote(
    {
      what: 'Send new FD rates',
      quote: "I'll send you the new rates by Friday",
      atSeconds: null,
      dueOn: '2026-11-06',
      remindOn: '2026-11-06',
    },
    '2026-10-31',
    null,
  );
  assert.equal(promise.kind, 'FOLLOW_UP');
  assert.equal(promise.remindOn, null);
  assert.match(promise.body, /^I promised: Send new FD rates by 6 Nov 2026\./);
});

test('the mock reading finds moments in the client lines and promises in the Agent lines', () => {
  const text =
    'Maya Lim: How was the trip?\nAmelia Tan: My daughter is getting married in March.\nMaya Lim: I will send you the new rates by Friday.';
  const reading = mockMemoryReading(text, 'TRANSCRIPT', 'Maya Lim', '2026-10-31', '2026-10-31');
  assert.deepEqual(reading.speakers, ['Maya Lim', 'Amelia Tan']);
  assert.equal(reading.moments.length, 1);
  assert.equal(reading.moments[0].kind, 'FAMILY');
  assert.equal(reading.moments[0].happensOn, '2027-03-01');
  assert.equal(reading.moments[0].remindOn, '2027-02-15');
  assert.equal(reading.promises.length, 1);
  assert.equal(reading.promises[0].dueOn, '2026-11-06');
});

test("a proposed problem becomes a case linked to the client, quoting the client's words", () => {
  const client = { clientId: '7f1d3c2a-0000-4000-8000-000000000001', name: 'Amelia Tan' };
  const issue = { category: 'TRANSACTION_DISPUTE', about: 'Lazada charged her twice.', quote: 'Lazada charged me twice', atSeconds: 75 };
  assert.deepEqual(issueCase(issue, 'TRANSCRIPT', '2026-10-30', client), {
    category: 'TRANSACTION_DISPUTE',
    clientName: 'Amelia Tan',
    clientRef: client.clientId,
    details: 'Lazada charged her twice.\n\nRaised in a meeting on 30 Oct 2026 at 01:15: “Lazada charged me twice”',
    proposedFrom: 'TRANSCRIPT',
  });

  const fromNotes = issueCase({ ...issue, atSeconds: null }, 'DEBRIEF', '2026-10-30', client);
  assert.equal(fromNotes.proposedFrom, 'DEBRIEF');
  assert.match(fromNotes.details, /\n\nFrom the agent's notes after talking on 30 Oct 2026: “Lazada charged me twice”$/);
});

test('the mock reading proposes problems the client raised, never the Agent', () => {
  const text =
    "Maya Lim: Anything else?\nNadia Salleh: Shopee refunded only half, S$45 is still missing.\nNadia Salleh: Also my surname has changed.\nMaya Lim: I'll check the refund for you.";
  const reading = mockMemoryReading(text, 'TRANSCRIPT', 'Maya Lim', '2026-10-31', '2026-10-31');
  assert.deepEqual(
    reading.issues.map((i) => i.category),
    ['TRANSACTION_DISPUTE', 'PERSONAL_DETAILS_CHANGE'],
  );
  assert.equal(reading.issues[0].quote, 'Shopee refunded only half, S$45 is still missing.');

  const notes = mockMemoryReading(
    'Mrs Tan has moved to Punggol and needs her address updated.',
    'DEBRIEF',
    null,
    '2026-10-31',
    '2026-10-31',
  );
  assert.deepEqual(
    notes.issues.map((i) => i.category),
    ['PERSONAL_DETAILS_CHANGE'],
  );
  assert.deepEqual(
    mockMemoryReading('Amelia Tan: The cherry blossoms were lovely.', 'TRANSCRIPT', 'Maya Lim', '2026-10-31', '2026-10-31').issues,
    [],
  );
});

test("the mock notetaker's transcript names both speakers and gives the reading a moment, a promise and a problem", () => {
  const text = mockNotetakerTranscript('Maya Lim', 'Amelia Tan');
  assert.deepEqual(speakersOf(text), ['Maya Lim', 'Amelia Tan']);
  assert.equal(guessAgentSpeaker(speakersOf(text), { firstName: 'Maya', lastName: 'Lim' }), 'Maya Lim');

  const reading = mockMemoryReading(text, 'TRANSCRIPT', 'Maya Lim', '2026-10-30', '2026-10-31');
  assert.deepEqual(
    reading.moments.map((m) => m.kind),
    ['FAMILY'],
  );
  assert.equal(reading.promises.length, 1);
  assert.equal(reading.promises[0].dueOn, '2026-11-06');
  assert.deepEqual(
    reading.issues.map((i) => i.category),
    ['TRANSACTION_DISPUTE'],
  );
});
