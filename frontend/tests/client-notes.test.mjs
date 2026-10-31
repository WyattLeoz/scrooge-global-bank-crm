import assert from 'node:assert/strict';
import { test } from 'node:test';
import { MAX_PINNED, pinBlocker, splitNotes } from '../src/lib/clientNotes.ts';

const note = (id, createdAt, pinned = false, body = 'A note') => ({ noteId: id, createdAt, pinned, body });

test('pinned facts keep the service order, and every note lists newest first', () => {
  const items = [
    note('fact-a', '2026-06-01T00:00:00Z', true),
    note('fact-b', '2026-09-01T00:00:00Z', true),
    note('old', '2026-03-01T00:00:00Z'),
    note('new', '2026-10-01T00:00:00Z'),
  ];
  const { pinned, notes } = splitNotes(items);
  assert.deepEqual(
    pinned.map((n) => n.noteId),
    ['fact-a', 'fact-b'],
  );
  assert.deepEqual(
    notes.map((n) => n.noteId),
    ['new', 'fact-b', 'fact-a', 'old'],
  );
});

test('a note can be pinned only when it is short and the client has room', () => {
  assert.equal(pinBlocker({ body: 'Best reached after 6pm', pinned: false }, 0), null);
  assert.match(pinBlocker({ body: 'x'.repeat(161), pinned: false }, 0), /160 characters/);
  assert.match(pinBlocker({ body: 'Short', pinned: false }, MAX_PINNED), /Unpin one first/);
  assert.equal(pinBlocker({ body: 'x'.repeat(161), pinned: true }, MAX_PINNED), null, 'unpinning is always allowed');
});
