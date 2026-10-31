import type { SpeechSession } from '@/api/clientRequests';
import { audioEvent, decodeMessage, readTranscript, toPcm16 } from '@/lib/transcribeStream';

/** The longest one take may run; the Agent can press again to carry on. */
export const MAX_TAKE_SECONDS = 180;
const CHUNK_SECONDS = 0.1;
const CLOSE_WAIT_MS = 4000;

export interface DictationHandlers {
  /** Everything heard so far: settled words, then the words still being spoken. */
  onWords: (settled: string, speaking: string) => void;
  onError: (message: string) => void;
}

export interface Dictation {
  /** Stops listening and resolves with the settled words once the speech service has finished. */
  stop: () => Promise<string>;
}

/** Where words the mock workspace "hears" come from, as the Transcribe stream would send them. */
export const MOCK_SPEECH =
  'Just had coffee with her at Tiong Bahru. Her daughter Rachel is getting married in March. ' +
  'Her fixed deposit matures on 12 December. I will send her the new FD rates by Friday.';

const TAP = `class Tap extends AudioWorkletProcessor {
  process(inputs) { const c = inputs[0] && inputs[0][0]; if (c) this.port.postMessage(c.slice(0)); return true; }
}
registerProcessor('pcm-tap', Tap);`;

/**
 * Streams the microphone to the speech service the case service signed an address for, and reports the words as they
 * come back. Audio goes from the browser to Amazon Transcribe only; nothing is recorded or kept.
 */
export async function startDictation(session: SpeechSession, handlers: DictationHandlers): Promise<Dictation> {
  if (session.url.startsWith('mock:')) return simulate(handlers);

  let stream: MediaStream;
  try {
    stream = await navigator.mediaDevices.getUserMedia({ audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true } });
  } catch {
    throw new Error('Allow the microphone for this site to speak your notes, or type them instead.');
  }
  const context = new AudioContext();
  const tapUrl = URL.createObjectURL(new Blob([TAP], { type: 'application/javascript' }));
  await context.audioWorklet.addModule(tapUrl);
  URL.revokeObjectURL(tapUrl);
  const source = context.createMediaStreamSource(stream);
  const tap = new AudioWorkletNode(context, 'pcm-tap');
  const mute = context.createGain();
  mute.gain.value = 0;
  source.connect(tap).connect(mute).connect(context.destination);

  const settled: string[] = [];
  let speaking = '';
  let closed: () => void = () => {};
  const finished = new Promise<void>((resolve) => {
    closed = resolve;
  });
  const socket = new WebSocket(session.url);
  socket.binaryType = 'arraybuffer';
  socket.onmessage = (event) => {
    let update: ReturnType<typeof readTranscript>;
    try {
      update = readTranscript(decodeMessage(event.data as ArrayBuffer));
    } catch {
      return;
    }
    if (!update) return;
    if ('error' in update) {
      handlers.onError(update.error);
      return;
    }
    settled.push(...update.final);
    speaking = update.partial;
    handlers.onWords(settled.join(' '), speaking);
  };
  socket.onerror = () => handlers.onError('The speech service could not be reached. Try again, or type your notes.');
  socket.onclose = () => closed();

  let pending: Float32Array[] = [];
  let pendingLength = 0;
  const chunk = Math.round(context.sampleRate * CHUNK_SECONDS);
  const flush = () => {
    if (pendingLength === 0 || socket.readyState !== WebSocket.OPEN) return;
    const joined = new Float32Array(pendingLength);
    let at = 0;
    for (const part of pending) {
      joined.set(part, at);
      at += part.length;
    }
    pending = [];
    pendingLength = 0;
    socket.send(audioEvent(toPcm16(joined, context.sampleRate, session.sampleRate)));
  };
  tap.port.onmessage = (event: MessageEvent<Float32Array>) => {
    pending.push(event.data);
    pendingLength += event.data.length;
    if (pendingLength >= chunk) flush();
  };

  return {
    stop: async () => {
      tap.port.onmessage = null;
      for (const track of stream.getTracks()) track.stop();
      flush();
      // An empty audio event ends the stream; Transcribe then sends its last words and closes.
      if (socket.readyState === WebSocket.OPEN) socket.send(audioEvent(new Uint8Array(0)));
      await Promise.race([finished, new Promise((resolve) => setTimeout(resolve, CLOSE_WAIT_MS))]);
      if (socket.readyState === WebSocket.OPEN || socket.readyState === WebSocket.CONNECTING) socket.close();
      void context.close();
      return [...settled, speaking].filter(Boolean).join(' ');
    },
  };
}

/** The mock workspace has no speech service: the words of {@link MOCK_SPEECH} arrive a few at a time instead. */
function simulate(handlers: DictationHandlers): Dictation {
  const sentences = MOCK_SPEECH.split(/(?<=\.)\s+/);
  const words = MOCK_SPEECH.split(' ');
  let heard = 0;
  const timer = setInterval(() => {
    heard = Math.min(words.length, heard + 3);
    const spoken = words.slice(0, heard).join(' ');
    const done = sentences.filter((_, i) => sentences.slice(0, i + 1).join(' ').length <= spoken.length).join(' ');
    handlers.onWords(done, spoken.slice(done.length).trim());
    if (heard === words.length) clearInterval(timer);
  }, 150);
  return {
    stop: async () => {
      clearInterval(timer);
      return words.slice(0, heard).join(' ');
    },
  };
}
