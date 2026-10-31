/**
 * Amazon Transcribe streaming over WebSocket, without the AWS SDK: audio goes out and words come back as AWS event
 * stream messages (a binary frame with typed headers and two CRC32 checksums). Pure, so it can be tested.
 */

const encoder = new TextEncoder();
const decoder = new TextDecoder();

const CRC_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    table[n] = c >>> 0;
  }
  return table;
})();

export function crc32(bytes: Uint8Array, seed = 0): number {
  let crc = (seed ^ 0xffffffff) >>> 0;
  for (const b of bytes) crc = (CRC_TABLE[(crc ^ b) & 0xff] ^ (crc >>> 8)) >>> 0;
  return (crc ^ 0xffffffff) >>> 0;
}

/** String-valued headers (type 7), the only kind Transcribe needs from a client. */
function encodeHeaders(headers: Record<string, string>): Uint8Array {
  const parts: number[] = [];
  for (const [name, value] of Object.entries(headers)) {
    const n = encoder.encode(name);
    const v = encoder.encode(value);
    parts.push(n.length, ...n, 7, (v.length >> 8) & 0xff, v.length & 0xff, ...v);
  }
  return Uint8Array.from(parts);
}

export function encodeMessage(headers: Record<string, string>, payload: Uint8Array): Uint8Array<ArrayBuffer> {
  const h = encodeHeaders(headers);
  const total = 12 + h.length + payload.length + 4;
  const out = new Uint8Array(total);
  const view = new DataView(out.buffer);
  view.setUint32(0, total);
  view.setUint32(4, h.length);
  view.setUint32(8, crc32(out.subarray(0, 8)));
  out.set(h, 12);
  out.set(payload, 12 + h.length);
  view.setUint32(total - 4, crc32(out.subarray(0, total - 4)));
  return out;
}

/** One chunk of 16-bit little-endian mono PCM. An empty chunk tells Transcribe the audio has ended. */
export function audioEvent(pcm: Uint8Array): Uint8Array<ArrayBuffer> {
  return encodeMessage({ ':content-type': 'application/octet-stream', ':event-type': 'AudioEvent', ':message-type': 'event' }, pcm);
}

export interface StreamMessage {
  headers: Record<string, string>;
  payload: Uint8Array;
}

/** Reads one message; throws if it is cut short or a checksum does not match. */
export function decodeMessage(data: ArrayBuffer | Uint8Array): StreamMessage {
  const bytes = data instanceof Uint8Array ? data : new Uint8Array(data);
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const total = view.getUint32(0);
  const headerLength = view.getUint32(4);
  if (total !== bytes.length || view.getUint32(8) !== crc32(bytes.subarray(0, 8))) throw new Error('Malformed stream message');
  if (view.getUint32(total - 4) !== crc32(bytes.subarray(0, total - 4))) throw new Error('Malformed stream message');
  const headers: Record<string, string> = {};
  let at = 12;
  const end = 12 + headerLength;
  while (at < end) {
    const nameLength = bytes[at];
    const name = decoder.decode(bytes.subarray(at + 1, at + 1 + nameLength));
    at += 1 + nameLength;
    const type = bytes[at];
    at += 1;
    if (type === 7 || type === 6) {
      const length = view.getUint16(at);
      headers[name] = decoder.decode(bytes.subarray(at + 2, at + 2 + length));
      at += 2 + length;
    } else {
      // Other header types carry nothing Transcribe sends that this needs; skip by their fixed sizes.
      const sizes: Record<number, number> = { 0: 0, 1: 0, 2: 1, 3: 2, 4: 4, 5: 8, 8: 8, 9: 16 };
      if (!(type in sizes)) throw new Error('Malformed stream message');
      at += sizes[type];
    }
  }
  return { headers, payload: bytes.subarray(end, total - 4) };
}

export interface TranscriptUpdate {
  /** Words Transcribe has settled on; they won't change. */
  final: string[];
  /** The words of the sentence still being spoken, which may still change. */
  partial: string;
}

/** The words in a TranscriptEvent, or an error message for an exception; null for anything else. */
export function readTranscript(message: StreamMessage): TranscriptUpdate | { error: string } | null {
  const type = message.headers[':message-type'];
  if (type === 'exception' || type === 'error') {
    const body = safeJson(decoder.decode(message.payload)) as { Message?: string } | null;
    return { error: body?.Message ?? message.headers[':exception-type'] ?? message.headers[':error-code'] ?? 'Transcription failed' };
  }
  if (message.headers[':event-type'] !== 'TranscriptEvent') return null;
  const body = safeJson(decoder.decode(message.payload)) as {
    Transcript?: { Results?: Array<{ IsPartial?: boolean; Alternatives?: Array<{ Transcript?: string }> }> };
  } | null;
  const update: TranscriptUpdate = { final: [], partial: '' };
  for (const result of body?.Transcript?.Results ?? []) {
    const text = result.Alternatives?.[0]?.Transcript?.trim() ?? '';
    if (!text) continue;
    if (result.IsPartial) update.partial = text;
    else update.final.push(text);
  }
  return update;
}

function safeJson(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

/** Float samples at the microphone's rate → 16-bit little-endian PCM at {@code rate}, by averaging. */
export function toPcm16(samples: Float32Array, fromRate: number, rate: number): Uint8Array {
  const ratio = fromRate / rate;
  const length = Math.floor(samples.length / ratio);
  const out = new DataView(new ArrayBuffer(length * 2));
  for (let i = 0; i < length; i++) {
    const start = Math.floor(i * ratio);
    const stop = Math.min(samples.length, Math.floor((i + 1) * ratio));
    let sum = 0;
    for (let j = start; j < stop; j++) sum += samples[j];
    const value = Math.max(-1, Math.min(1, stop > start ? sum / (stop - start) : 0));
    out.setInt16(i * 2, value < 0 ? value * 0x8000 : value * 0x7fff, true);
  }
  return new Uint8Array(out.buffer);
}
