import type { ClientNoteKind } from '@/api/schema';
import type { MemoryMoment, MemoryPromise, MemorySource, ProposedIssue, RequestCategory } from '@/api/clientRequests';

/**
 * The mock workspace's stand-in for the case service's client memory reading. No model: a few keyword rules find
 * moments and problems in the client's lines and promises in the Agent's, with dates worked out the same way, so the
 * dialog can be tried and tested offline. It is not what the real reading finds.
 */

const LINE =
  /^(?:\[?\(?(\d{1,2}:\d{2}(?::\d{2})?)\)?\]?\s*[-–]?\s*)?([^:[\]()]{1,60}?)\s*(?:\[?\(?(\d{1,2}:\d{2}(?::\d{2})?)\)?\]?)?\s*:\s+(.+)$/;
const RULES: Array<[ClientNoteKind, RegExp]> = [
  ['FAMILY', /\b(daughter|son|wife|husband|mum|mother|dad|father|grand\w*|baby|wedding|married|birthday|anniversary)\b/i],
  ['FOLLOW_UP', /\b(matur\w*|deposit|FD|retir\w*|house|flat|BTO|car|school fees|loan|insurance)\b/i],
  ['PERSONAL', /\b(holiday|trip|travel\w*|surgery|hospital|marathon|graduat\w*)\b/i],
  ['PREFERENCE', /\b(prefer\w*|rather|whatsapp|don't call|email me)\b/i],
];
const PROMISE = /\b(I'll|I will|I'd|let me)\b/i;
const ISSUES: Array<[RequestCategory, RegExp]> = [
  [
    'TRANSACTION_DISPUTE',
    /\b(charged (me |us )?twice|double[- ]charged|didn't make|did not make|isn't (his|hers|mine)|never made|unauthori[sz]ed|refund\w*|dispute\w*|fraud\w*|still missing)\b/i,
  ],
  [
    'PERSONAL_DETAILS_CHANGE',
    /\b(moved (house|home|to)|new address|mailing address|surname|change of name|new (phone|mobile) number|new email)\b/i,
  ],
];
const MONTHS = ['jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'oct', 'nov', 'dec'];
const WEEKDAYS = ['sunday', 'monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday'];

interface Said {
  speaker: string;
  text: string;
  at: number | null;
}

const iso = (d: Date) => d.toISOString().slice(0, 10);
const day = (s: string) => new Date(`${s}T00:00:00Z`);
const plus = (s: string, days: number) => iso(new Date(day(s).getTime() + days * 86_400_000));
const later = (a: string, b: string) => (a > b ? a : b);

function lines(text: string, source: MemorySource): Said[] {
  const out: Said[] = [];
  let cueAt: number | null = null;
  for (const raw of text.split(/\r?\n/)) {
    const cue = /^\s*(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[.,]\d{1,3}\s*-->/.exec(raw);
    if (cue) {
      cueAt = Number(cue[1] ?? 0) * 3600 + Number(cue[2]) * 60 + Number(cue[3]);
      continue;
    }
    // A WebVTT voice tag names the speaker the way "Name:" does.
    const line = raw
      .replace(/^<v(?:\.[^\s>]*)?\s+([^>]+)>/, '$1: ')
      .replace(/<[^>]+>/g, ' ')
      .trim();
    if (!line || /^WEBVTT$|^\d+$/.test(line)) continue;
    const m = source === 'TRANSCRIPT' ? LINE.exec(line) : null;
    if (m) {
      const time = m[1] ?? m[3];
      const [mm, ss] = (time ?? '').split(':').map(Number);
      out.push({ speaker: m[2].trim(), text: m[4].trim(), at: time ? mm * 60 + ss : cueAt });
    } else {
      out.push({ speaker: out.at(-1)?.speaker ?? '', text: line, at: out.at(-1)?.at ?? null });
    }
  }
  // One sentence each, so a line with a moment and a promise yields both.
  return out.flatMap((s) => s.text.split(/(?<=[.!?])\s+/).map((text) => ({ ...s, text })));
}

function sentenceWith(text: string, rule: RegExp) {
  return text.split(/(?<=[.!?])\s+/).find((s) => rule.test(s)) ?? text;
}

/** A month or "12 December" → the next time it comes round; a weekday, "tomorrow" or "next week" → from the meeting. */
function dateIn(text: string, meeting: string): { on: string; precision: 'DAY' | 'MONTH' } | null {
  const lower = text.toLowerCase();
  const year = Number(meeting.slice(0, 4));
  const month = MONTHS.findIndex((m) => new RegExp(`\\b${m}[a-z]*\\b`).test(lower));
  if (month >= 0) {
    const dayOf = /\b(\d{1,2})(?:st|nd|rd|th)?\s+[a-z]+/.exec(lower);
    const mm = String(month + 1).padStart(2, '0');
    if (dayOf) {
      const dd = String(Number(dayOf[1])).padStart(2, '0');
      const thisYear = `${year}-${mm}-${dd}`;
      return { on: thisYear >= meeting ? thisYear : `${year + 1}-${mm}-${dd}`, precision: 'DAY' };
    }
    const first = `${month + 1 < Number(meeting.slice(5, 7)) ? year + 1 : year}-${mm}-01`;
    return { on: first, precision: 'MONTH' };
  }
  const weekday = WEEKDAYS.findIndex((w) => lower.includes(w));
  if (weekday >= 0) {
    const from = day(meeting).getUTCDay();
    return { on: plus(meeting, (weekday - from + 7) % 7 || 7), precision: 'DAY' };
  }
  if (/\btomorrow\b/.test(lower)) return { on: plus(meeting, 1), precision: 'DAY' };
  if (/\bnext week\b/.test(lower)) return { on: plus(meeting, 7), precision: 'DAY' };
  return null;
}

export function mockMemoryReading(text: string, source: MemorySource, agentSpeaker: string | null, meeting: string, today: string) {
  const said = lines(text, source);
  const speakers = source === 'TRANSCRIPT' ? [...new Set(said.map((s) => s.speaker).filter(Boolean))] : [];
  const agent = speakers.length > 0 ? agentSpeaker : null;
  const isAgent = (s: Said) => speakers.length === 0 || s.speaker.toLowerCase() === (agent ?? '').toLowerCase();
  const moments: MemoryMoment[] = [];
  const promises: MemoryPromise[] = [];
  const issues: ProposedIssue[] = [];
  for (const s of said) {
    const timed = speakers.length > 0 ? s.at : null;
    const issue = speakers.length > 0 && isAgent(s) ? undefined : ISSUES.find(([, r]) => r.test(s.text));
    if (issue && issues.length < 3) {
      issues.push({ category: issue[0], about: shortly(s.text), quote: s.text, atSeconds: timed });
    }
    if (isAgent(s) && PROMISE.test(s.text) && promises.length < 5) {
      const quote = sentenceWith(s.text, PROMISE);
      const due = dateIn(quote, meeting)?.on ?? null;
      promises.push({
        what: quote.replace(/[.!]$/, ''),
        quote,
        atSeconds: timed,
        dueOn: due,
        remindOn: later(due ?? plus(meeting, 2), today),
      });
      continue;
    }
    if (speakers.length > 0 && isAgent(s)) continue;
    const rule = RULES.find(([, r]) => r.test(s.text));
    if (!rule || moments.length >= 8) continue;
    const quote = sentenceWith(s.text, rule[1]);
    const when = dateIn(quote, meeting);
    let remindOn: string | null = null;
    if (when) {
      const ahead = when.precision === 'DAY' ? plus(when.on, -7) : plus(when.on, -14);
      const candidate = later(ahead, later(plus(meeting, 1), today));
      remindOn = candidate <= when.on ? candidate : null;
    }
    moments.push({
      kind: rule[0],
      about: shortly(quote),
      quote,
      atSeconds: timed,
      happensOn: when?.on ?? null,
      precision: when?.precision ?? null,
      remindOn,
    });
  }
  return { speakers, agent, moments, promises, issues };
}

/** The first eight words, standing in for the model's short summary. */
function shortly(text: string) {
  return text
    .split(/\s+/)
    .slice(0, 8)
    .join(' ')
    .replace(/[.!,?]$/, '');
}

/**
 * What the mock notetaker heard in a call between the Agent and their client, as the case service hands it over: WebVTT
 * with each speaker's name from the call. Scripted so the mock reading finds a moment, a promise and a problem in it.
 */
export function mockNotetakerTranscript(agent: string, client: string): string {
  const first = client.split(' ')[0];
  return `WEBVTT

00:00:02.000 --> 00:00:05.500
<v ${agent}>Thanks for making time today, ${first}. How was the holiday?

00:00:06.000 --> 00:00:11.000
<v ${client}>Lovely, thank you. And my son Ethan starts university in August.

00:01:20.000 --> 00:01:26.000
<v ${client}>Also, I was charged twice for the same dinner last week. Can you look into it?

00:01:27.000 --> 00:01:33.000
<v ${agent}>Of course. I will raise it today and call you back by Friday.
`;
}
