import assert from 'node:assert/strict';
import { test } from 'node:test';
import { audioEvent, crc32, decodeMessage, encodeMessage, readTranscript, toPcm16 } from '../src/lib/transcribeStream.ts';

const encoder = new TextEncoder();

test('crc32 matches the standard check value', () => {
  assert.equal(crc32(encoder.encode('123456789')), 0xcbf43926);
});

test('an audio event is a framed message Transcribe can read back', () => {
  const pcm = Uint8Array.from([1, 2, 3, 4]);
  const frame = audioEvent(pcm);
  const view = new DataView(frame.buffer);
  assert.equal(view.getUint32(0), frame.length);
  const message = decodeMessage(frame);
  assert.deepEqual(message.headers, {
    ':content-type': 'application/octet-stream',
    ':event-type': 'AudioEvent',
    ':message-type': 'event',
  });
  assert.deepEqual([...message.payload], [1, 2, 3, 4]);
  // An empty event ends the stream.
  assert.equal(decodeMessage(audioEvent(new Uint8Array(0))).payload.length, 0);
});

test('a damaged message is refused', () => {
  const frame = audioEvent(Uint8Array.from([9, 9]));
  frame[frame.length - 5] ^= 0xff;
  assert.throws(() => decodeMessage(frame), /Malformed/);
});

test('transcript events give settled words and the words still being spoken; exceptions give a message', () => {
  const event = (body) =>
    encodeMessage({ ':event-type': 'TranscriptEvent', ':message-type': 'event' }, encoder.encode(JSON.stringify(body)));
  const update = readTranscript(
    decodeMessage(
      event({
        Transcript: {
          Results: [
            { IsPartial: false, Alternatives: [{ Transcript: 'Her daughter is getting married in March.' }] },
            { IsPartial: true, Alternatives: [{ Transcript: 'I will send' }] },
          ],
        },
      }),
    ),
  );
  assert.deepEqual(update, { final: ['Her daughter is getting married in March.'], partial: 'I will send' });

  const failure = encodeMessage(
    { ':exception-type': 'BadRequestException', ':message-type': 'exception' },
    encoder.encode(JSON.stringify({ Message: 'Your request timed out' })),
  );
  assert.deepEqual(readTranscript(decodeMessage(failure)), { error: 'Your request timed out' });
  assert.equal(readTranscript(decodeMessage(encodeMessage({ ':event-type': 'Other', ':message-type': 'event' }, new Uint8Array(0)))), null);
});

test('microphone samples become 16 kHz little-endian 16-bit PCM', () => {
  const samples = new Float32Array([1, 1, 1, -1, -1, -1, 0, 0, 0]);
  const pcm = toPcm16(samples, 48_000, 16_000);
  const view = new DataView(pcm.buffer);
  assert.equal(pcm.length, 6);
  assert.equal(view.getInt16(0, true), 32767);
  assert.equal(view.getInt16(2, true), -32768);
  assert.equal(view.getInt16(4, true), 0);
});
